package com.readforge.app.narration

import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel

class NarrationBridge(
    private val activity: Activity,
    messenger: BinaryMessenger,
    pageProvider: NarrationPageProvider = { _,_ -> null },
    progressSink: NarrationProgressSink? = null,
) {
    private val methods=MethodChannel(messenger,"readforge/narration")
    private val events=EventChannel(messenger,"readforge/narrationEvents")
    private val handler=Handler(Looper.getMainLooper())
    private var observer:((Map<String,Any?>)->Unit)?=null
    private var disposed=false

    init {
        NarrationController.provide(activity,pageProvider,progressSink)
        methods.setMethodCallHandler(::invoke)
        events.setStreamHandler(object:EventChannel.StreamHandler {
            override fun onListen(arguments:Any?,sink:EventChannel.EventSink?) {
                unlisten()
                if(sink!=null&&!disposed){
                    val link:(Map<String,Any?>)->Unit={state->sink.success(state)}
                    observer=link;NarrationController.listen(link)
                }
            }
            override fun onCancel(arguments:Any?) { unlisten() }
        })
    }

    private fun number(call:MethodCall,key:String):Number? =
        (call.arguments as? Number) ?: (call.arguments as? Map<*,*>)?.get(key) as? Number

    private fun invoke(call:MethodCall,result:MethodChannel.Result){
        if(Looper.myLooper()!=Looper.getMainLooper()){
            handler.post { invoke(call,result) };return
        }
        if(disposed){result.error("detached","Narration panel is no longer attached.",null);return}
        try {
            when(call.method){
                "load"->{
                    val id=call.argument<String>("id")?.takeIf { it.isNotBlank()&&it.length<=160 }
                    val title=call.argument<String>("title")?.take(160)?.takeIf { it.isNotBlank() } ?: "Untitled document"
                    val list=call.argument<List<*>>("pages").orEmpty()
                    val start=number(call,"startPage")?.toInt()?.coerceAtLeast(0) ?: 0
                    val total=number(call,"totalPages")?.toInt() ?: start+list.size
                    if(id==null||total !in 1..50000||start>=total||list.size>8||
                        list.any { it !is String||it.length>250000 }||start+list.size>total){
                        result.error("document","Provide a valid document ID, page count and a bounded page window.",null);return
                    }
                    val doc=NarrationDocument(id,title,total,start,list.map { it as String })
                    NarrationController.load(doc,number(call,"page")?.toInt() ?: start,number(call,"sentence")?.toInt() ?: 0)
                    result.success(NarrationController.state())
                }
                "state"->result.success(NarrationController.state())
                "position"->{
                    val id=(call.arguments as? String) ?: call.argument<String>("id")
                    result.success(id?.let(NarrationController::position))
                }
                "play","resume"->{
                    val token=NarrationController.allowStart()
                    if(token==null){result.error("no_document","Open a document first.",null);return}
                    try{
                        val start=Intent(activity,NarrationService::class.java).setAction(NarrationService.START)
                            .putExtra(NarrationService.PERMIT,token)
                        activity.startForegroundService(start)
                        result.success(null)
                    }catch(_:Exception){
                        NarrationController.startFailed(token)
                        result.error("foreground_denied","Android did not allow narration to start. Try again with ReadForge open.",null)
                    }
                }
                "pause"->{NarrationController.pause();result.success(null)}
                "stop"->{NarrationController.stop();result.success(null)}
                "next"->{NarrationController.next();result.success(null)}
                "previous"->{NarrationController.previous();result.success(null)}
                "seek"->{
                    val page=number(call,"page")?.toInt()
                    val sentence=number(call,"sentence")?.toInt() ?: 0
                    if(page==null||page<0||sentence<0){result.error("position","Choose a valid page and sentence.",null);return}
                    NarrationController.seek(page,sentence);result.success(null)
                }
                "setSpeed"->{
                    val v=number(call,"value")?.toFloat()
                    if(v==null||!v.isFinite()||v !in .5f..3f){result.error("speed","Choose a speed from 0.5× to 3×.",null);return}
                    NarrationController.setSpeed(v);result.success(null)
                }
                "setPitch"->{
                    val v=number(call,"value")?.toFloat()
                    if(v==null||!v.isFinite()||v !in .5f..2f){result.error("pitch","Choose a pitch from 0.5 to 2.",null);return}
                    NarrationController.setPitch(v);result.success(null)
                }
                "setVoice"->{
                    val id=(call.arguments as? String) ?: (call.arguments as? Map<*,*>)?.get("id") as? String
                    NarrationController.setVoice(id)
                    result.success(null)
                }
                "voices"->NarrationController.voices { items,error->
                    if(!disposed){
                        if(error==null)result.success(items)
                        else result.error("tts_engine",error,null)
                    }
                }
                "setSleep"->{
                    val minutes=number(call,"minutes")?.toInt()
                    if(minutes==null||minutes !in 0..180){result.error("sleep","Choose 0 to 180 minutes.",null);return}
                    NarrationController.setSleep(minutes);result.success(null)
                }
                "dictionary"->result.success(NarrationController.dictionary())
                "setPronunciation"->{
                    val values=(call.arguments as? Map<*,*>)?.get("entries") as? Map<*,*>
                    val cleaned=values.orEmpty().entries.filter { it.key is String&&it.value is String }
                        .associate{it.key as String to it.value as String}
                    NarrationController.setDictionary(cleaned);result.success(NarrationController.dictionary())
                }
                else->result.notImplemented()
            }
        }catch(_:Exception){result.error("narration","The document or narration controls could not be loaded.",null)}
    }

    private fun unlisten() {
        observer?.let(NarrationController::unlisten)
        observer=null
    }

    fun dispose(){
        if(disposed)return
        disposed=true;unlisten();methods.setMethodCallHandler(null);events.setStreamHandler(null)
    }
}
