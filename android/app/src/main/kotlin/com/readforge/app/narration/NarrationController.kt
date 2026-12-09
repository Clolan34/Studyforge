package com.readforge.app.narration

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import org.json.JSONObject
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

internal data class NarrationDocument(val id: String,val title: String,val totalPages: Int,val startPage: Int,val initial: List<String>)
typealias NarrationPageProvider = (String,Int) -> String?
typealias NarrationProgressSink = (String,Int,Int) -> Unit

internal object NarrationController {
    private val main=Handler(Looper.getMainLooper())
    private val worker=Executors.newSingleThreadExecutor { task ->
        Thread(task,"readforge-narration-io").apply { isDaemon=true }
    }
    private val listeners=mutableSetOf<(Map<String,Any?>)->Unit>()
    private val voiceWaiters=mutableListOf<(List<Map<String,String>>?,String?)->Unit>()
    private var prefsContext: Context?=null
    private var provider: NarrationPageProvider?=null
    private var progress: NarrationProgressSink?=null
    private var service: NarrationService?=null
    private var document: NarrationDocument?=null
    private var currentPage=0
    private var currentSentence=0
    private var currentChunk=0
    private var sentences:List<NarrationSentence>?=null
    private var speed=1f
    private var pitch=1f
    private var voiceId:String?=null
    private var dictionary:Map<String,String> = emptyMap()
    private var dictionaryPattern:Regex?=null
    private var sleep:Runnable?=null
    private var sleepAt:Long?=null
    private var wanted=false
    private var playing=false
    private var loading=false
    private var completed=false
    private var error:String?=null
    private var request=0L
    private var playPermit=0L
    private var lastCheckpoint:Triple<String,Int,Int>?=null
    private var utterance:String?=null
    private var utteranceTimeout:Runnable?=null
    private var wake:PowerManager.WakeLock?=null
    private var wakeUntil=0L
    private var engine:TextToSpeech?=null
    private var engineInitialized=false
    private var engineLoading=false
    private var engineGeneration=0
    private var initTimeout:Runnable?=null
    private var audio:AudioManager?=null
    private var focus:AudioFocusRequest?=null
    private val attributes=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    fun provide(context: Context, getPage: NarrationPageProvider, writeProgress: NarrationProgressSink?) {
        val app=context.applicationContext
        if(prefsContext==null){
            val prefs=app.getSharedPreferences("readforge_narration",Context.MODE_PRIVATE)
            speed=prefs.getFloat("speed",1f).coerceIn(.5f,3f)
            pitch=prefs.getFloat("pitch",1f).coerceIn(.5f,2f)
            voiceId=prefs.getString("voice",null)
            prefs.getString("pronunciation",null)?.let { json ->
                runCatching {
                    val saved=JSONObject(json)
                    updateDictionary(saved.keys().asSequence().associateWith { key->saved.getString(key) })
                }
            }
        }
        prefsContext=app;provider=getPage;progress=writeProgress
    }

    fun attachService(link:NarrationService) { service=link }
    fun detachService(link:NarrationService) {
        if(service!==link)return
        service=null
        haltPlayback(clearSleep=true)
        emit()
        if(listeners.isEmpty())releaseEngine()
    }

    fun listen(sink:(Map<String,Any?>)->Unit){listeners+=sink;sink(state())}
    fun unlisten(sink:(Map<String,Any?>)->Unit){
        listeners-=sink
        if(listeners.isEmpty()&&service==null&&!wanted)releaseEngine()
    }

    fun state():Map<String,Any?> = mapOf(
        "id" to document?.id,"title" to document?.title,"totalPages" to document?.totalPages,
        "page" to currentPage,"sentence" to currentSentence,"playing" to wanted,"speaking" to playing,
        "loading" to loading,"completed" to completed,
        "sentenceText" to sentences?.getOrNull(currentSentence)?.text,
        "sentenceCount" to sentences?.size,"error" to error,
        "speed" to speed,"pitch" to pitch,"voiceId" to voiceId,"sleepUntil" to sleepAt,
    )

    fun position(id:String):Map<String,Int>? {
        if(document?.id==id)return mapOf("page" to currentPage,"sentence" to currentSentence)
        val prefs=prefsContext?.getSharedPreferences("readforge_narration",Context.MODE_PRIVATE) ?: return null
        val raw=prefs.getString("position."+id,null) ?: return null
        return raw.split(':').mapNotNull { it.toIntOrNull() }.takeIf { it.size==2 }
            ?.let { mapOf("page" to it[0],"sentence" to it[1]) }
    }

    fun load(doc:NarrationDocument,page:Int,sentence:Int) {
        if(document?.id==doc.id && (wanted || service!=null)) {
            document=doc;emit();return
        }
        haltPlayback(clearSleep=true)
        document=doc
        completed=false
        error=null
        currentPage=page.coerceIn(0,doc.totalPages-1)
        currentSentence=sentence.coerceAtLeast(0)
        currentChunk=0;sentences=null
        resolve(currentPage,currentSentence,1,false)
    }

    fun allowStart():Long? {
        if(document==null)return null
        playPermit=++request
        wanted=true
        loading=true
        error=null
        emit()
        return playPermit
    }

    fun canStart(permit:Long)=permit!=0L&&permit==playPermit&&wanted

    fun startFailed(permit:Long) {
        if(canStart(permit)) {
            haltPlayback(clearSleep=false)
            error="Android did not allow background reading to start. Open ReadForge and try again."
            emit()
        }
    }

    fun startFromService(permit:Long) {
        if(!canStart(permit))return
        playPermit=0
        resume()
    }

    fun resume(){
        val d=document ?: return
        if(service==null)return
        if(playing)return
        wanted=true
        loading=true
        error=null
        if(completed){
            completed=false
            currentPage=0;currentSentence=0;currentChunk=0;sentences=null
        }
        if(!acquireFocus()){
            fail("Audio is being used by another app. Try playing again when it is available.")
            return
        }
        sustainWakeLease()
        initializeEngine()
        if(sentences==null)resolve(currentPage,currentSentence,1,true)
        else maybeSpeak()
        emit()
    }

    fun pause(){
        if(!wanted&&!playing&&!loading)return
        haltPlayback(clearSleep=false)
        emit()
    }

    fun stop() {
        haltPlayback(clearSleep=true)
        error=null
        val previous=service
        service=null
        emit()
        previous?.end()
    }

    fun seek(page:Int,sentence:Int) {
        val d=document ?: return
        val continuePlaying=wanted&&service!=null
        invalidateSpeech()
        error=null;completed=false
        currentPage=page.coerceIn(0,d.totalPages-1)
        currentSentence=sentence.coerceAtLeast(0);currentChunk=0;sentences=null
        resolve(currentPage,currentSentence,1,continuePlaying)
    }

    fun next(){
        val d=document ?: return
        val list=sentences
        if(list==null){seek(currentPage,currentSentence+1);return}
        if(currentSentence+1<list.size){advanceLocal(currentSentence+1);return}
        if(currentPage+1<d.totalPages) resolve(currentPage+1,0,1,wanted)
        else complete()
    }

    fun previous(){
        if(document==null)return
        if(currentSentence>0&&sentences!=null){advanceLocal(currentSentence-1);return}
        if(currentPage>0){resolve(currentPage-1,Int.MAX_VALUE,-1,wanted);return}
        if(sentences!=null)advanceLocal(0)
    }

    private fun advanceLocal(sentence:Int){
        invalidateSpeech()
        currentSentence=sentence
        currentChunk=0
        completed=false; error=null
        checkpoint()
        maybeSpeak()
        emit()
    }

    private fun resolve(page:Int,sentence:Int,direction:Int,resume:Boolean){
        val doc=document ?: return
        val epoch=++request
        val getPage=provider
        invalidateSpeech()
        loading=true
        emit()
        // Work in the same process as the local database, never in a Flutter callback
        // and never on the UI thread. Blank pages are skipped in navigation order.
        worker.execute {
            var found:Pair<Int,List<NarrationSentence>>?=null
            var problem=false
            try{
                var index=page
                while(index in 0 until doc.totalPages){
                    val inline=doc.initial.getOrNull(index-doc.startPage)
                    val text=inline?.takeIf { it.isNotBlank() } ?: getPage?.invoke(doc.id,index) ?: inline
                    val parts=text?.let { NarrationText.sentences(it) }.orEmpty()
                    if(parts.isNotEmpty()){found=index to parts;break}
                    index+=direction
                }
            }catch(_:Exception){problem=true}
            val ready=found
            main.post {
                if(request!=epoch||document?.id!=doc.id)return@post
                loading=false
                if(ready==null){
                    if(problem)fail("Unable to read local text for this page.")
                    else if(page==0&&direction>0)fail("This document has no readable text. Scan an image-based page with OCR first.")
                    else if(resume&&direction>0) {
                        // Position remains on the last spoken sentence when trailing pages are blank.
                        complete()
                    } else {
                        error="No readable sentences in this direction."
                        if(resume && direction<0 && wanted)maybeSpeak()
                        emit()
                    }
                    return@post
                }
                currentPage=ready.first;sentences=ready.second
                currentSentence=if(ready.first!=page&&direction>=0)0 else sentence.coerceIn(0,ready.second.lastIndex)
                currentChunk=0;completed=false;error=null
                checkpoint()
                if(resume&&wanted)maybeSpeak()
                emit()
            }
        }
    }

    private fun checkpoint() {
        val doc=document ?: return
        val p=currentPage;val s=currentSentence
        val mark = Triple(doc.id,p,s)
        if(lastCheckpoint==mark)return
        lastCheckpoint=mark
        prefsContext?.getSharedPreferences("readforge_narration",Context.MODE_PRIVATE)
            ?.edit()?.putString("position."+doc.id,"$p:$s")?.apply()
        val sink=progress ?: return
        worker.execute { runCatching { sink(doc.id,p,s) } }
    }

    private fun complete(){
        completed=true
        haltPlayback(clearSleep=true)
        emit()
        val previous=service
        service=null
        previous?.end()
    }

    fun setSpeed(value:Float){speed=value.coerceIn(.5f,3f);persistSettings();emit()}
    fun setPitch(value:Float){pitch=value.coerceIn(.5f,2f);persistSettings();emit()}
    fun setVoice(value:String?){
        voiceId=value?.takeIf { it.isNotBlank()&&it.length<=240 }
        persistSettings()
        emit()
    }

    fun setDictionary(values:Map<String,String>){
        updateDictionary(values)
        persistSettings()
    }

    private fun updateDictionary(values:Map<String,String>){
        dictionary=values.entries.take(40).filter { (w,pronunciation)->
            w.isNotBlank()&&w.length<=48&&pronunciation.isNotBlank()&&pronunciation.length<=80
        }.associate { it.key.lowercase(Locale.ROOT) to it.value }
        dictionaryPattern=if(dictionary.isEmpty())null else
            Regex("(?<![\\p{L}\\p{N}_])(?:"+dictionary.keys.sortedByDescending(String::length)
                .joinToString("|"){Regex.escape(it)}+")(?![\\p{L}\\p{N}_])",RegexOption.IGNORE_CASE)
    }

    fun dictionary():Map<String,String> = dictionary

    private fun persistSettings(){
        prefsContext?.getSharedPreferences("readforge_narration",Context.MODE_PRIVATE)?.edit()
            ?.putFloat("speed",speed)?.putFloat("pitch",pitch)?.putString("voice",voiceId)
            ?.putString("pronunciation",JSONObject(dictionary).toString())?.apply()
    }

    fun setSleep(minutes:Int){
        sleep?.let(main::removeCallbacks);sleep=null;sleepAt=null
        if(minutes in 1..180){
            sleepAt=System.currentTimeMillis()+minutes*60000L
            val expires=Runnable {
                sleep=null;sleepAt=null
                pause();emit()
            }
            sleep=expires
            main.postDelayed(expires,minutes*60000L)
        }
        emit()
    }

    fun voices(reply:(List<Map<String,String>>?,String?)->Unit){
        if(engineInitialized){reply(availableVoices().map(::voiceMap),null);return}
        voiceWaiters+=reply
        initializeEngine()
    }

    private fun voiceMap(v:Voice)=mapOf("id" to v.name,"name" to v.name,"locale" to v.locale.toLanguageTag())
    private fun availableVoices():List<Voice> = runCatching {
        engine?.voices.orEmpty().filter {
            !it.isNetworkConnectionRequired && "notInstalled" !in it.features
        }.sortedWith(compareBy<Voice>{it.locale.toLanguageTag()}.thenBy{it.name})
    }.getOrDefault(emptyList())

    private fun initializeEngine(){
        val context=prefsContext ?: return
        if(engineInitialized||engineLoading)return
        engineLoading=true
        val generation=++engineGeneration
        val timeout=Runnable{ if(engineGeneration==generation&&engineLoading)engineFailed("Android text-to-speech did not start. Check system text-to-speech settings.") }
        initTimeout=timeout
        main.postDelayed(timeout,7000)
        try {
            engine=TextToSpeech(context){ code ->
                main.post {
                    if(generation!=engineGeneration)return@post
                    main.removeCallbacks(timeout);initTimeout=null
                    engineLoading=false
                    if(code!=TextToSpeech.SUCCESS){engineFailed("No Android text-to-speech engine is available.");return@post}
                    val local=engine ?: return@post
                    engineInitialized=true
                    local.setAudioAttributes(attributes)
                    local.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
                        override fun onStart(id:String?) { main.post {
                            if(id==utterance&&wanted){playing=true;loading=false;checkpoint();emit()}
                        } }
                        override fun onDone(id:String?) { main.post {
                            if(id==utterance&&wanted){
                                utterance=null
                                utteranceTimeout?.let(main::removeCallbacks);utteranceTimeout=null
                                val chunks=sentences?.getOrNull(currentSentence)?.chunks.orEmpty()
                                if(currentChunk+1<chunks.size){currentChunk++;maybeSpeak()}
                                else {currentChunk=0;next()}
                            }
                        } }
                        @Deprecated("Android callback")
                        override fun onError(id:String?){reportError(id)}
                        override fun onError(id:String?,errorCode:Int){reportError(id)}
                        private fun reportError(id:String?){main.post{
                            if(id==utterance&&wanted)fail("The chosen offline voice could not read this sentence. Try another installed voice.")
                        }}
                    })
                    val options=availableVoices().map(::voiceMap)
                    voiceWaiters.toList().also { voiceWaiters.clear() }.forEach { it(options,null) }
                    if(wanted)maybeSpeak()
                }
            }
        }catch(_:Exception){engineFailed("No Android text-to-speech engine is available.")}
    }

    private fun maybeSpeak(){
        if(!wanted||!engineInitialized||sentences==null||utterance!=null)return
        val local=engine ?: return
        val options=availableVoices()
        val locale=Locale.getDefault()
        val selected=options.find{it.name==voiceId}
            ?:options.firstOrNull{it.locale==locale}
            ?:options.firstOrNull{it.locale.language==locale.language}
            ?:options.firstOrNull{it.locale.language=="en"}
            ?:options.firstOrNull()
        if(selected==null){fail("No installed offline voice is available. Download a voice in Android text-to-speech settings.");return}
        val phrase=sentences?.getOrNull(currentSentence)?.chunks?.getOrNull(currentChunk) ?: return
        if(local.setVoice(selected)!=TextToSpeech.SUCCESS||local.setSpeechRate(speed)!=TextToSpeech.SUCCESS||
            local.setPitch(pitch)!=TextToSpeech.SUCCESS){
            fail("Android could not configure this voice. Try another installed voice.");return
        }
        val candidate=dictionaryPattern?.replace(phrase){ hit->dictionary[hit.value.lowercase(Locale.ROOT)] ?: hit.value } ?: phrase
        // Keep the original chunk rather than dropping text if custom pronunciations expand it too far.
        val safe=if(candidate.length<=TextToSpeech.getMaxSpeechInputLength())candidate else phrase
        val id=UUID.randomUUID().toString()
        utterance=id
        loading=!playing
        sustainWakeLease()
        if(local.speak(safe,TextToSpeech.QUEUE_FLUSH,null,id)!=TextToSpeech.SUCCESS){
            fail("Android could not start the offline voice.")
        }else{
            val limit=(30000L + safe.length * 145L / speed.toDouble()).toLong().coerceIn(45000L,780000L)
            val stalled=Runnable {
                if(id==utterance && wanted)fail("The offline voice stopped responding. Try resuming or choose a different installed voice.")
            }
            utteranceTimeout=stalled
            main.postDelayed(stalled,limit)
        }
    }

    private fun engineFailed(message:String){
        releaseEngine()
        voiceWaiters.toList().also { voiceWaiters.clear() }.forEach { it(null,message) }
        if(wanted)fail(message)
    }

    private fun releaseEngine(){
        engineGeneration++
        initTimeout?.let(main::removeCallbacks);initTimeout=null
        engineLoading=false;engineInitialized=false
        engine?.let { runCatching { it.stop();it.shutdown() } }
        engine=null
    }

    private fun acquireFocus():Boolean{
        if(focus!=null)return true
        val manager=prefsContext?.getSystemService(AudioManager::class.java) ?: return false
        val token=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes)
            .setWillPauseWhenDucked(true).setOnAudioFocusChangeListener({ change->
                if(change in listOf(AudioManager.AUDIOFOCUS_LOSS,AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)){
                    pause()
                }
            },main).build()
        if(manager.requestAudioFocus(token)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED)return false
        audio=manager;focus=token;return true
    }

    private fun sustainWakeLease(){
        val now=SystemClock.elapsedRealtime()
        if(wake?.isHeld==true && wakeUntil-now>795000L)return
        try {
            val power=prefsContext?.getSystemService(PowerManager::class.java) ?: return
            val lease=wake ?: power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"ReadForge:Narration").apply { setReferenceCounted(false) }
            if(lease.isHeld)lease.release()
            wake=lease
            lease.acquire(14*60*1000L)
            wakeUntil=now+14*60*1000L
        }catch(_:Exception){wake=null;wakeUntil=0L}
    }

    private fun dropWakeLease(){
        wake?.let { lease->runCatching { if(lease.isHeld)lease.release() } }
        wake=null;wakeUntil=0L
    }

    private fun invalidateSpeech(){
        utteranceTimeout?.let(main::removeCallbacks);utteranceTimeout=null
        utterance=null
        runCatching { engine?.stop() }
        playing=false
    }

    private fun haltPlayback(clearSleep:Boolean){
        request++
        playPermit=0L
        wanted=false;loading=false;currentChunk=0
        invalidateSpeech()
        focus?.let { runCatching { audio?.abandonAudioFocusRequest(it) } };focus=null;audio=null
        dropWakeLease()
        if(clearSleep){sleep?.let(main::removeCallbacks);sleep=null;sleepAt=null}
    }

    private fun fail(message:String){
        error=message
        haltPlayback(clearSleep=false)
        emit()
        val previous=service
        service=null
        previous?.end()
    }

    private fun emit(){
        val view=state()
        listeners.toList().forEach { runCatching { it(view) } }
        service?.update(view)
    }
}
