package com.example.myapplicationproject.wake

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import com.example.myapplicationproject.R

class WakeAudio(private val context: Context) {
    private var player: MediaPlayer? = null
    companion object {
        val ids = listOf("energy","classic","gentle","funny","electronic","system")
        val labels = listOf("活力起床","經典鬧鐘","輕柔喚醒","逗趣音效","電子節奏","系統預設鬧鐘")
    }
    fun play(id: String, loop: Boolean): Boolean {
        stop()
        val resource = when(id) {
            "energy" -> R.raw.wake_energy
            "classic" -> R.raw.wake_classic
            "gentle" -> R.raw.wake_gentle
            "funny" -> R.raw.wake_funny
            "electronic" -> R.raw.wake_electronic
            else -> 0
        }
        val uri = if(resource != 0) Uri.parse("android.resource://${context.packageName}/$resource")
            else RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val p = MediaPlayer()
        return try {
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            p.setDataSource(context,uri);p.isLooping=loop;p.prepare();p.start();player=p;true
        } catch(_: Exception) { p.release();false }
    }
    fun stop() { player?.let { runCatching { it.stop() };it.release() };player=null }
}
