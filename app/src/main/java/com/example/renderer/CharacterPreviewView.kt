package com.example.renderer

import android.content.Context
import android.opengl.GLSurfaceView
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.model.RiggedCharacter
import com.example.model.StageBackdrop
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs

class InteractiveCharacterGLView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    val renderer: GlCharacterRenderer = GlCharacterRenderer()
) : GLSurfaceView(context, attrs) {

    constructor(context: Context, renderer: GlCharacterRenderer) : this(context, null, renderer)

    private var prevX = 0f
    private var prevY = 0f
    private var downX = 0f
    private var downY = 0f

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            renderer.cameraDistance = (renderer.cameraDistance / detector.scaleFactor).coerceIn(1.6f, 6.5f)
            return true
        }
    })

    init {
        setEGLContextClientVersion(2)
        setRenderer(object : Renderer {
            override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
                renderer.initGl()
            }

            override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
                renderer.resize(width, height)
            }

            override fun onDrawFrame(gl: GL10?) {
                renderer.drawLiveFrame()
            }
        })
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                prevX = event.x
                prevY = event.y
                downX = event.x
                downY = event.y
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress && event.pointerCount == 1) {
                    val dx = event.x - prevX
                    val dy = event.y - prevY
                    renderer.cameraYawDeg = (renderer.cameraYawDeg - dx * 0.45f) % 360f
                    renderer.cameraPitchDeg = (renderer.cameraPitchDeg + dy * 0.35f).coerceIn(-30f, 65f)
                }
                prevX = event.x
                prevY = event.y
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (abs(event.x - downX) < 12f && abs(event.y - downY) < 12f) {
                    performClick()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return true
    }
}

@Composable
fun CharacterPreviewView(
    renderer: GlCharacterRenderer,
    character: RiggedCharacter?,
    animationId: String,
    comboSequenceIds: List<String>,
    isPlaying: Boolean,
    playbackSpeed: Float,
    backdrop: StageBackdrop,
    showWireframe: Boolean,
    autoOrbit: Boolean,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val glViewHolder = remember { arrayOfNulls<InteractiveCharacterGLView>(1) }

    LaunchedEffect(
        character, animationId, comboSequenceIds, isPlaying,
        playbackSpeed, backdrop, showWireframe, autoOrbit
    ) {
        renderer.character = character
        renderer.activeAnimationId = animationId
        renderer.comboSequenceIds = comboSequenceIds
        renderer.isPlaying = isPlaying
        renderer.playbackSpeed = playbackSpeed
        renderer.backdrop = backdrop
        renderer.showWireframe = showWireframe
        renderer.autoOrbit = autoOrbit
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> glViewHolder[0]?.onResume()
                Lifecycle.Event.ON_PAUSE -> glViewHolder[0]?.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    AndroidView(
        factory = { ctx ->
            renderer.character = character
            renderer.activeAnimationId = animationId
            renderer.comboSequenceIds = comboSequenceIds
            renderer.isPlaying = isPlaying
            renderer.playbackSpeed = playbackSpeed
            renderer.backdrop = backdrop
            renderer.showWireframe = showWireframe
            renderer.autoOrbit = autoOrbit
            InteractiveCharacterGLView(ctx, renderer).also {
                glViewHolder[0] = it
            }
        },
        update = {
            renderer.character = character
            renderer.activeAnimationId = animationId
            renderer.comboSequenceIds = comboSequenceIds
            renderer.isPlaying = isPlaying
            renderer.playbackSpeed = playbackSpeed
            renderer.backdrop = backdrop
            renderer.showWireframe = showWireframe
            renderer.autoOrbit = autoOrbit
        },
        modifier = modifier
    )
}
