package com.highmolee.venomsymbiote

import android.graphics.Bitmap

/** Thin JNI surface to the C++ symbiote engine (libvenom.so). */
object NativeBridge {
    init {
        System.loadLibrary("venom")
    }

    external fun nativeInit(filesDir: String, width: Int, height: Int)
    external fun nativeSetViewport(width: Int, height: Int)
    external fun nativeFrameWidth(): Int
    external fun nativeFrameHeight(): Int
    external fun nativeLogicalWidth(): Int
    external fun nativeLogicalHeight(): Int
    external fun nativeArgbStep(): Int
    external fun nativeTick(dt: Float, ax: Float, ay: Float, az: Float): Int
    external fun nativeBlitFrame(bitmap: Bitmap): Boolean
    external fun nativeBlitFrameArgb(bitmap: Bitmap): Boolean
    external fun nativeTouchBBox(out: IntArray): Boolean
    external fun nativeHitTest(x: Int, y: Int): Boolean
    external fun nativeTapAt(x: Float, y: Float, count: Int)
    external fun nativeToggleHudRepair()
    external fun nativeHudMode(): Int
    external fun nativeNextTheme()
    external fun nativeTheme(): Int
    external fun nativeSetTheme(theme: Int)
    external fun nativeTriggerImpactTest()
    external fun nativeDemo(action: String)
    external fun nativeSpawnBug()
    external fun nativeEmitSymbol(type: String)
    external fun nativeFeedEcho(text: String)
    external fun nativeHunt(action: Int)
    external fun nativeLlmRequestNow()
    external fun nativeStimContact()
    external fun nativePushAudio(samples: ShortArray, count: Int)
    external fun nativeSetLlmReply(json: String?)
    external fun nativeShutdown()
    external fun nativeStateName(): String
    external fun nativeLlmNotes(): String
    external fun nativeEnergy(): Float
    external fun nativeSleeping(): Int
    external fun nativeStudentEmotion(): Int
    external fun nativeStudentDesire(): Int
    external fun nativeStudentBehavior(): Int
    external fun nativeFpsMilli(): Int
    external fun nativeAudioMilli(): Int

    /** Called from C++ venom_tick (render/UI thread) when a mother-planet request is due. */
    @JvmStatic
    fun onLlmRequest(payload: String): Boolean {
        return LlmWorker.enqueue(payload)
    }
}
