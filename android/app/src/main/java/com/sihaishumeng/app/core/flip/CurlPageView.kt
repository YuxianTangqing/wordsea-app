package com.sihaishumeng.app.core.flip
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View

/**
 * 批⑩R7（M398）仿真翻页盖层——真圆柱卷页条带引擎（站主拍板重做：起点/番茄式
 * 「纸贴着手指卷起来」；批⑩R6 贝塞尔平面镜像退役——2D 反射没有曲面/纸背/动态投影，
 * 观感差到极致的根因）。
 *
 * 几何=CurlGeometry（web M342 flip-curl.ts 直译）：折线过手指 F ⊥ 拖向 v̂；纸长守恒
 * 解卷角；条带映射 s(σ) 卷起/翻折/透视缩短。绘制序：
 * ①平铺侧位图（(X−F)·v̂≥0 半平面裁剪）→ ②折线落影带（0..shadowW 渐变）→
 * ③条带 σ 降序（翻折面盖住卷起面）：ψ≤π/2 正面=源带位图仿射映射+逐带明暗+脊线高光；
 * ψ>π/2 纸背=素色纸面（迎光亮度）。逐带变换链=clip(源带多边形)→translate(F)→
 * rotate(−ang)→scale(k,1)→translate(tx)——k=(sb−sa)/(b−a) 含翻折负值镜像；搭缝外扩
 * CURL_SEAM_PX 防发丝缝。
 *
 * 透明洞模型不变：盖层只画纸相关内容，未覆盖处透出 WebView 实时新页；动画终态=d
 * 出页+尾段 alpha 渐出→撤层零跳变。跨章 hold、edge 章缘阻尼同前。eink=零光影零渐变。
 */
class CurlPageView(context: Context) : View(context) {

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val backPaint = Paint()
    private val shadowPaint = Paint()
    private val camera = Camera()
    private val camMatrix = Matrix()
    private val bandPath = Path()
    private val pageRectF = RectF()

    // ── 会话绘制态（FlipController 驱动） ──
    var pageX = 0f
        private set
    var pageW = 0f
        private set
    private var pageH = 0f
    private var pageY = 0f
    private var bgColor = 0xFFF5F0E6.toInt()
    private var einkMode = false
    private var bitmap: Bitmap? = null

    /** 会话快照 */
    internal var mode = Mode.HIDDEN
        private set
    internal var dir = 1
        private set
    /** 卷页输入：起手点 c0 与平滑拖向 v̂（页内局部坐标）+ 剥起纸长 d（px） */
    private var c0x = 0f
    private var c0y = 0f
    private var vx = 1f
    private var vy = 0f
    private var peelD = 0f
    /** 终态渐出（动画尾段 d 出页后 alpha 收零=撤层零跳变） */
    private var fadeAlpha = 1f

    enum class Mode { HIDDEN, DRAG_PAGE, DRAG_EDGE, ANIM_PAGE, ANIM_EDGE, HOLD }

    fun configure(pageRect: RectF, bg: Int, dark: Boolean, eink: Boolean) {
        val loc = IntArray(2)
        getLocationInWindow(loc)
        pageX = pageRect.left - loc[0]
        pageY = pageRect.top - loc[1]
        pageW = pageRect.width()
        pageH = pageRect.height()
        pageRectF.set(0f, 0f, pageW, pageH)
        bgColor = bg
        einkMode = eink
    }

    fun setBitmap(bmp: Bitmap?) {
        bitmap = bmp
    }

    fun show(mode: Mode, dir: Int) {
        this.mode = mode
        this.dir = dir
        fadeAlpha = 1f
        visibility = VISIBLE
        invalidate()
    }

    /** 卷页驱动更新（批⑩R7：c0/v̂/d——A/F 贝塞尔输入随 R6 退役） */
    fun updateCurl(
        mode: Mode,
        dir: Int,
        c0x: Float,
        c0y: Float,
        vx: Float,
        vy: Float,
        d: Float,
        fade: Float = 1f,
    ) {
        this.mode = mode
        this.dir = dir
        this.c0x = c0x
        this.c0y = c0y
        this.vx = vx
        this.vy = vy
        this.peelD = max(0f, d)
        this.fadeAlpha = fade
        invalidate()
    }

    fun hide() {
        mode = Mode.HIDDEN
        visibility = GONE
        invalidate()
    }

    override fun onTouchEvent(event: android.view.MotionEvent?): Boolean = false

    override fun onDraw(canvas: Canvas) {
        when (mode) {
            Mode.HIDDEN -> return
            Mode.HOLD -> { drawHoldFrame(canvas); return }
            Mode.DRAG_EDGE, Mode.ANIM_EDGE -> { drawEdge(canvas); return }
            else -> drawCurl(canvas)
        }
    }

    // ══ 跨章 hold 终态：整页 bg+右缘纸边 ══

    private fun drawHoldFrame(canvas: Canvas) {
        backPaint.color = bgColor
        canvas.drawRect(pageX, pageY, pageX + pageW, pageY + pageH, backPaint)
        if (!einkMode) {
            val edge = pageX + pageW
            shadowPaint.shader = LinearGradient(
                edge - pageW * 0.10f, 0f, edge, 0f,
                Color.TRANSPARENT, 0x33000000, Shader.TileMode.CLAMP
            )
            canvas.drawRect(edge - pageW * 0.10f, pageY, edge, pageY + pageH, shadowPaint)
            shadowPaint.shader = null
        }
    }

    // ══ edge 模式：M170 章缘刚体小角度阻尼（22° 封顶） ══

    private var edgeTheta = 0f

    fun updateEdge(mode: Mode, dir: Int, theta: Float) {
        this.mode = mode
        this.dir = dir
        this.edgeTheta = theta
        invalidate()
    }

    private fun drawEdge(canvas: Canvas) {
        val bmp = bitmap
        if (bmp == null) {
            backPaint.color = bgColor
            canvas.drawRect(pageX, pageY, pageX + pageW, pageY + pageH, backPaint)
            return
        }
        val angle = -edgeTheta * dirSign()
        val (scale, opacity) = FlipDynamics.underShadow(edgeTheta)
        if (opacity > 0.01f && !einkMode) {
            val fromX = if (dir == 1) pageX + pageW - pageW * scale else pageX
            shadowPaint.shader = LinearGradient(
                fromX, 0f, fromX + pageW * scale, 0f,
                (opacity * 255).toInt().shl(24), Color.TRANSPARENT, Shader.TileMode.CLAMP
            )
            canvas.drawRect(
                min(fromX, fromX + pageW * scale), pageY,
                max(fromX, fromX + pageW * scale), pageY + pageH, shadowPaint
            )
            shadowPaint.shader = null
        }
        camera.save()
        camera.rotateY(angle)
        camera.getMatrix(camMatrix)
        camera.restore()
        val pivotX = if (dir == 1) pageX else pageX + pageW
        camMatrix.preTranslate(-pivotX, -(pageY + pageH / 2f))
        camMatrix.postTranslate(pivotX, pageY + pageH / 2f)
        canvas.drawBitmap(bmp, camMatrix, paint)
    }

    private fun dirSign(): Float = if (dir == 1) 1f else -1f

    // ══ page 模式：真圆柱卷页条带引擎（批⑩R7 几何内核） ══

    private fun polyToPath(poly: List<Pt>?): Path? {
        if (poly == null) return null
        val p = bandPath
        p.reset()
        p.moveTo(poly[0].x, poly[0].y)
        for (i in 1 until poly.size) p.lineTo(poly[i].x, poly[i].y)
        p.close()
        return p
    }

    private fun dimColor(c: Int, f: Float): Int = Color.rgb(
        (Color.red(c) * (1 - f)).toInt(),
        (Color.green(c) * (1 - f)).toInt(),
        (Color.blue(c) * (1 - f)).toInt(),
    )

    /** 纸背素色：bgColor × 亮度（0..1） */
    private fun paperBackColor(shade: Float): Int = Color.rgb(
        (Color.red(bgColor) * shade).toInt().coerceIn(0, 255),
        (Color.green(bgColor) * shade).toInt().coerceIn(0, 255),
        (Color.blue(bgColor) * shade).toInt().coerceIn(0, 255),
    )

    private fun drawCurl(canvas: Canvas) {
        val w = pageW
        val h = pageH
        if (w <= 0f || h <= 0f) return
        val bmp = bitmap
        val d = peelD
        val vu = unitPt(Pt(vx, vy))
        val c0 = Pt(c0x.coerceIn(0f, w), c0y.coerceIn(0f, h))
        val peelFull = peelFullOf(c0, vu, w, h)
        val g = curlGeom(c0, vu, d, w, peelFull)

        canvas.save()
        canvas.translate(pageX, pageY)
        canvas.saveLayerAlpha(pageRectF, (fadeAlpha * 255).toInt().coerceIn(0, 255), Canvas.ALL_SAVE_FLAG)

        if (d < 1f) {
            // 平铺帧（未起卷）：整页原样
            if (bmp != null) canvas.drawBitmap(bmp, null, pageRectF, paint)
            else { backPaint.color = bgColor; canvas.drawRect(pageRectF, backPaint) }
            canvas.restore()
            canvas.restore()
            return
        }

        val angRad = atan2(vu.y.toDouble(), vu.x.toDouble()).toFloat()
        val angDeg = Math.toDegrees(angRad.toDouble()).toFloat()
        val oversize = w + h // 变换系填充矩形尺寸（clip 已限界，超画无害）

        // ── ① 平铺侧（(X−F)·v̂ ≥ 0）：位图按半平面裁剪 ──
        val flatPoly = clipPageBand(g, w, h, 0f, Float.MAX_VALUE)
        val flatPath = polyToPath(flatPoly)
        if (flatPath != null) {
            canvas.save()
            canvas.clipPath(flatPath)
            if (bmp != null) canvas.drawBitmap(bmp, null, pageRectF, paint)
            else { backPaint.color = bgColor; canvas.drawRect(pageRectF, backPaint) }
            canvas.restore()
        }

        // ── ② 掀页落影带（0 ≤ proj ≤ shadowW；随卷筒位置实时走） ──
        if (!einkMode) {
            val shadowPoly = clipPageBand(g, w, h, 0f, w * CURL_SHADOW_W)
            val shadowPath = polyToPath(shadowPoly)
            if (shadowPath != null) {
                shadowPaint.shader = LinearGradient(
                    g.f.x, g.f.y, g.f.x + vu.x * w * CURL_SHADOW_W, g.f.y + vu.y * w * CURL_SHADOW_W,
                    (min(0.38f, 0.15f + g.p * 0.3f) * 255).toInt().shl(24), Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
                canvas.save()
                canvas.clipPath(shadowPath)
                canvas.drawRect(pageRectF, shadowPaint)
                canvas.restore()
                shadowPaint.shader = null
            }
        }

        // ── ③ 条带 σ 降序（翻折面盖住卷起面） ──
        val stripPx = if (einkMode) CURL_STRIP_PX_EINK else CURL_STRIP_PX
        val strips = stripPlan(g, stripPx)
        for (idx in strips.indices.reversed()) {
            val st = strips[idx]
            if (st.skip) continue
            // 搭缝外扩：源带 [a−s, b+s]（a 钳 ≥0）、目标带同向各扩 seam
            val seam = CURL_SEAM_PX
            val sgn = if (st.sb >= st.sa) 1f else -1f
            val aE = max(0f, st.a - seam)
            val bE = st.b + seam
            val saE = st.sa - sgn * seam
            val sbE = st.sb + sgn * seam
            val k = if (bE - aE > 1e-4f) (sbE - saE) / (bE - aE) else 1f
            val tx = saE + bE * k
            val bandPoly = clipPageBand(g, w, h, -bE, -aE)
            val bandPath0 = polyToPath(bandPoly)
            if (bandPath0 == null) continue
            canvas.save()
            canvas.clipPath(bandPath0)
            canvas.translate(g.f.x, g.f.y)
            canvas.rotate(-angDeg)
            canvas.scale(k, 1f)
            canvas.translate(tx, 0f)
            if (st.psi <= PI_F / 2f) {
                // 正面：源带位图（翻折前仅正面条带画位图）
                if (bmp != null) canvas.drawBitmap(bmp, 0f, 0f, paint)
                else { backPaint.color = bgColor; canvas.drawRect(pageRectF, backPaint) }
                if (!einkMode) {
                    // 逐带明暗：正面压暗（脊线最暗）
                    backPaint.color = ((1f - st.shade) * 255).toInt().shl(24)
                    canvas.drawRect(-oversize, -oversize, 2 * oversize, 2 * oversize, backPaint)
                    // 脊线高光带
                    if (st.psi >= CURL_SPINE_LO && st.psi <= CURL_SPINE_HI) {
                        backPaint.color = (CURL_SPINE_A * 255).toInt().shl(24) or 0xFFFFFF
                        canvas.drawRect(-oversize, -oversize, 2 * oversize, 2 * oversize, backPaint)
                    }
                }
            } else {
                // 纸背：素色纸面（迎光亮度）
                backPaint.color = paperBackColor(if (einkMode) 1f else st.shade)
                canvas.drawRect(-oversize, -oversize, 2 * oversize, 2 * oversize, backPaint)
            }
            canvas.restore()
        }

        canvas.restore() // alpha layer
        canvas.restore()
    }
}
