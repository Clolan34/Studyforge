package com.readforge.app.narration

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder

class NarrationService : Service() {
    companion object {
        const val START="com.readforge.app.narration.START"
        private const val PLAY="com.readforge.app.narration.RESUME"
        private const val PAUSE="com.readforge.app.narration.PAUSE"
        private const val STOP="com.readforge.app.narration.STOP"
        private const val NEXT="com.readforge.app.narration.NEXT"
        private const val PREVIOUS="com.readforge.app.narration.PREVIOUS"
        const val PERMIT="readforge.startPermit"
        private const val CHANNEL="readforge-narration"
        private const val NOTIFICATION_ID=6017
    }

    private var foreground=false
    private var hasReceiver=false
    private lateinit var session:MediaSession
    private var lastNoticeKey=""
    private var lastTitle=""
    private val unplug=object:BroadcastReceiver(){
        override fun onReceive(context:Context?,intent:Intent?){
            if(intent?.action==AudioManager.ACTION_AUDIO_BECOMING_NOISY)NarrationController.pause()
        }
    }

    override fun onCreate(){
        super.onCreate()
        val notices=getSystemService(NotificationManager::class.java)
        val channel=NotificationChannel(CHANNEL,"Reading playback",NotificationManager.IMPORTANCE_LOW)
        channel.description="Controls for reading started inside ReadForge."
        channel.setSound(null,null)
        notices?.createNotificationChannel(channel)
        session=MediaSession(this,"ReadForge Narration").apply {
            @Suppress("DEPRECATION")
            setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
            setCallback(object:MediaSession.Callback(){
                override fun onPlay(){NarrationController.resume()}
                override fun onPause(){NarrationController.pause()}
                override fun onStop(){NarrationController.stop()}
                override fun onSkipToNext(){NarrationController.next()}
                override fun onSkipToPrevious(){NarrationController.previous()}
            })
        }
        runCatching {
            val filter=IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            if(Build.VERSION.SDK_INT>=33)registerReceiver(unplug,filter,Context.RECEIVER_NOT_EXPORTED)
            else {
                @Suppress("DEPRECATION")
                registerReceiver(unplug,filter)
            }
            hasReceiver=true
        }
        NarrationController.attachService(this)
    }

    override fun onBind(intent:Intent?):IBinder?=null

    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        when(intent?.action){
            START->{
                val token=intent.getLongExtra(PERMIT,0L)
                if(!foreground){
                    try{
                        val notice=notification(NarrationController.state())
                        if(Build.VERSION.SDK_INT>=29)startForeground(NOTIFICATION_ID,notice,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
                        else startForeground(NOTIFICATION_ID,notice)
                        foreground=true
                        session.isActive=true
                    }catch(_:Exception){
                        NarrationController.startFailed(token)
                        end()
                        return START_NOT_STICKY
                    }
                }
                if(NarrationController.canStart(token))NarrationController.startFromService(token)
                else if(NarrationController.state()["playing"]!=true)end()
            }
            PLAY->if(foreground)NarrationController.resume() else stopSelf(startId)
            PAUSE->if(foreground)NarrationController.pause() else stopSelf(startId)
            NEXT->if(foreground)NarrationController.next() else stopSelf(startId)
            PREVIOUS->if(foreground)NarrationController.previous() else stopSelf(startId)
            STOP->NarrationController.stop()
            else->stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    internal fun update(view:Map<String,Any?>){
        if(!foreground)return
        val book=view["title"] as? String ?: "ReadForge"
        if(book!=lastTitle){
            lastTitle=book
            session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,book)
                .putString(MediaMetadata.METADATA_KEY_ARTIST,"ReadForge offline narration").build())
        }
        val active=view["playing"]==true
        val buffering=active&&view["loading"]==true
        val state=when{
            buffering->PlaybackState.STATE_BUFFERING
            active->PlaybackState.STATE_PLAYING
            else->PlaybackState.STATE_PAUSED
        }
        session.setPlaybackState(PlaybackState.Builder().setActions(
            PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
                PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        ).setState(state,PlaybackState.PLAYBACK_POSITION_UNKNOWN,if(active)(view["speed"] as? Number)?.toFloat() ?: 1f else 0f).build())
        val noticeKey=listOf(book,view["page"],active,buffering).joinToString("|")
        if(lastNoticeKey!=noticeKey){
            lastNoticeKey=noticeKey
            runCatching { getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID,notification(view)) }
        }
    }

    private fun action(action:String,label:String,icon:Int,request:Int):Notification.Action {
        val explicit=Intent(this,NarrationService::class.java).setAction(action)
        return Notification.Action.Builder(icon,label,PendingIntent.getService(this,request,explicit,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()
    }

    private fun notification(view:Map<String,Any?>):Notification {
        val active=view["playing"]==true
        val book=(view["title"] as? String)?.takeIf { it.isNotBlank() } ?: "ReadForge"
        val page=((view["page"] as? Number)?.toInt() ?: 0)+1
        val range=(view["totalPages"] as? Number)?.toInt()
        val status=when { view["loading"]==true&&active->"Preparing offline voice"
            active->"Reading page $page"
            else->"Paused at page $page" }
        val screen=packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val open=screen?.let { PendingIntent.getActivity(this,80,it,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        return Notification.Builder(this,CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(book).setContentText(if(range!=null)"$status of $range" else status)
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_TRANSPORT).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(true).setShowWhen(false).setOngoing(active)
            .addAction(action(PREVIOUS,"Previous sentence",android.R.drawable.ic_media_previous,81))
            .addAction(if(active)action(PAUSE,"Pause",android.R.drawable.ic_media_pause,82) else action(PLAY,"Play",android.R.drawable.ic_media_play,83))
            .addAction(action(NEXT,"Next sentence",android.R.drawable.ic_media_next,84))
            .addAction(action(STOP,"Stop",android.R.drawable.ic_menu_close_clear_cancel,85))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0,1,2))
            .build()
    }

    internal fun end(){
        if(foreground)stopForeground(STOP_FOREGROUND_REMOVE)
        foreground=false
        stopSelf()
    }

    override fun onDestroy(){
        if(hasReceiver)runCatching { unregisterReceiver(unplug) }
        session.isActive=false
        session.release()
        NarrationController.detachService(this)
        super.onDestroy()
    }
}
