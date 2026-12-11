package com.example.carwithin

import android.app.Application
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build

/**
 * 进程级音频策略。
 *
 * CarWith 投屏时用 REMOTE_SUBMIX 抓本机媒体声音；如果我们自己播的音频也落进那条
 * 旁路，手机上会听不到（日志却仍显示“已写出”）。这里在进程级声明“可被采集范围：无”，
 * AudioTrack 侧还会再声明一次并核对真实出口，两层兜底。
 *
 * API 29 以下没有这个接口，保持系统默认；音频开关默认也是关的，见
 * [ProjectionService.audioEnabled]。
 */
class CarWithinApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                getSystemService(AudioManager::class.java)
                    ?.setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE)
            }
        }
    }
}
