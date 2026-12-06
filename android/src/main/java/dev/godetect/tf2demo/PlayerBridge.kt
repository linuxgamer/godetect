package dev.godetect.tf2demo

/**
 * JNI entry points for the 3D player.
 *
 * Everything except [nativeSnapshot] must run on the GLSurfaceView GL thread:
 * call it from the renderer or post it with `GLSurfaceView.queueEvent`.
 * [nativeSnapshot] is safe from the UI thread; it only reads a plain JSON
 * snapshot published by the GL thread.
 */
object PlayerBridge {
    init {
        System.loadLibrary("demo_analysis_android")
    }

    external fun nativeInitGl(): Boolean
    external fun nativeOpen(demo: String, tf2Dir: String, markers: String, tick: Int, steamId: Long)
    external fun nativePoll()
    external fun nativeRender(width: Int, height: Int)
    external fun nativeSnapshot(): String

    /** Drains mixed stereo samples into [buffer]; returns how many were written. */
    external fun nativeAudioRead(buffer: FloatArray): Int
    external fun nativeMarkers(): String
    external fun nativeSetTick(tick: Double)
    external fun nativeSetPlaying(playing: Boolean)
    external fun nativeSetSpeed(index: Int)
    external fun nativeSetCamera(mode: String, steamId: Long)
    external fun nativeLook(dx: Float, dy: Float)
    external fun nativeZoom(factor: Float)

    /** Free-camera stick axes in -1..1: forward, side, up, plus a speed multiplier. */
    external fun nativeSetFly(forward: Float, side: Float, up: Float, speed: Float)

    /** Glow outlines: "off", "everyone", "enemies" or "teammates". */
    external fun nativeSetGlow(mode: String)

    external fun nativeSetVoiceChat(enabled: Boolean)
    external fun nativeSetRenderScale(scale: Float)
    external fun nativeDestroy()
}
