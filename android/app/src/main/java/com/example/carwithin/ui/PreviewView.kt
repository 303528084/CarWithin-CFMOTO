package com.example.carwithin.ui

import android.content.Context
import android.graphics.Rect
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.example.carwithin.DiagLog
import com.example.carwithin.ProjectionService

/**
 * CarLife 预览 + 触控回传。
 *
 * 「全屏」/「卡片」：同一个 View 类被两处布局复用，日志里不带 mode 就分不清是谁在裁切。
 */
internal class PreviewView(
    context: Context,
    private val service: ProjectionService,
    private val mode: String,
) : SurfaceView(context), SurfaceHolder.Callback {
    private var surface: Surface? = null
    private var dragging = false
    private var lastX = 0f
    private var lastY = 0f
    /** 上次记录过的「框/可见/画布」三元组，避免每次布局都刷一行日志。 */
    private var loggedGeometry: String? = null

    init {
        holder.addCallback(this)
        contentDescription = "CarLife 画面与触控区域"
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surface = holder.surface
        service.attachPreview(holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        cancelTouch()
        surface?.let(service::detachPreview)
        surface = null
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        reportGeometry()
    }

    /**
     * 自检并记录「预览框尺寸 / 实际可见尺寸 / 协商画布」三者的关系。
     *
     * 为什么要这条日志：`send()` 用**本 View 的宽高**做归一化，`ProjectionService.touch()`
     * 再用**协商画布**乘回去，所以框比例一旦和画布比例不一致，触摸落点就整体偏移；
     * 框一旦比父容器大（旧版 `fillMaxWidth()+aspectRatio` 在横屏就是 460dp 塞进 411dp），
     * 上下会被裁掉而不是被缩放——这两种错都很难靠肉眼看出来，只能靠日志。
     *
     * 只在「框/可见/画布」任一项变化时打一行，不随每次布局刷屏。
     */
    internal fun reportGeometry() {
        val frameWidth = width
        val frameHeight = height
        if (frameWidth <= 0 || frameHeight <= 0) return
        val canvas = service.state.value
        if (canvas.width <= 0 || canvas.height <= 0) return
        val visible = Rect()
        getGlobalVisibleRect(visible)
        // 窗口尺寸用来区分「框比窗口大」（布局 bug）和「框没超窗口、只是被滚动容器裁掉」。
        val windowView = rootView as? android.view.View
        val windowWidth = windowView?.width ?: 0
        val windowHeight = windowView?.height ?: 0
        val key = frameWidth.toString() + "x" + frameHeight + "|" + visible.width() + "x" +
            visible.height() + "|" + canvas.width + "x" + canvas.height + "|" +
            windowWidth + "x" + windowHeight
        if (key == loggedGeometry) return
        loggedGeometry = key
        val frameRatio = frameWidth.toFloat() / frameHeight
        val canvasRatio = canvas.width.toFloat() / canvas.height
        val drift = Math.round((frameRatio / canvasRatio - 1f) * 100f)
        val clipped = visible.height() < frameHeight || visible.width() < frameWidth
        DiagLog.log(
            "UI",
            "预览框=" + frameWidth + "x" + frameHeight +
                " 可见=" + visible.width() + "x" + visible.height() +
                " 画布=" + canvas.width + "x" + canvas.height +
                " 比例差=" + drift + "%" +
                " 模式=" + mode +
                " 窗口=" + windowWidth + "x" + windowHeight +
                if (clipped) " 被裁切：触摸落点与肉眼位置会不一致" else "",
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = send(event, MotionEvent.ACTION_DOWN)
                if (dragging) parent.requestDisallowInterceptTouchEvent(true)
                return dragging
            }
            MotionEvent.ACTION_MOVE -> if (dragging) send(event, MotionEvent.ACTION_MOVE)
            MotionEvent.ACTION_UP -> {
                if (!dragging) return false
                send(event, MotionEvent.ACTION_UP)
                dragging = false
                parent.requestDisallowInterceptTouchEvent(false)
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelTouch()
                return true
            }
        }
        return dragging
    }

    override fun performClick(): Boolean = super.performClick()

    private fun send(event: MotionEvent, action: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        lastX = (event.x / width).coerceIn(0f, 1f)
        lastY = (event.y / height).coerceIn(0f, 1f)
        return service.touch(action, lastX, lastY)
    }

    private fun cancelTouch() {
        if (dragging) {
            service.touch(MotionEvent.ACTION_UP, lastX, lastY)
            parent?.requestDisallowInterceptTouchEvent(false)
            dragging = false
        }
    }
}
