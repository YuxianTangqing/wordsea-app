package com.sihaishumeng.app.core.flip
import kotlin.math.atan2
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
 * 批⑩R8（M399）仿真翻页盖层——对角折线卷页引擎（Harism 式重做，站主拍板：
 * 批⑩R7 直线折线圆柱引擎「跟手感差/回弹与翻页动画生硬/卡顿掉帧」全否）。
 *
 * 几何=CurlGeometry（批⑩R8）：折线恒过手指 F 与书脊侧锚角 A（锁定时冻结、对半区
 * 对角）；t̂=unit(F−A)、v̂=perp(t̂) 指向书脊侧（x<0）；卷曲纸长 Lc=折线外全部纸长
 * **全量卷起**（Harism 语义——小拖即大卷，页面即时响应=跟手感来源）；平铺侧绕书脊
 * 刚体扭转 β=FLAT_TILT_MAX×p（p=手指向书脊水平进度）——整页含卷曲一并绕书脊抬升
 * （刚性旋转=折线处零接缝）；纸背=前页位图条带内镜像+透墨压暗（真纸背透字）。
 *
 * 绘制序（全部在归一坐标=书脊在左；dir=-1 画布镜像，位图经 bitmapMatrix 反镜像
 * 保正字）：
 * ①落影带（未旋转帧，落在底页实时新页上：源带 [0,shadowW] 沿 v̂，随 p 渐深）→
 * ②Camera.rotateY(β) 绕书脊（整页抬升）→
 * ③平铺侧位图（(X−F)·v̂≤0 半平面裁剪）+书脊装订暗渐变 →
 * ④条带 σ 降序（翻折面盖住卷起面）：正面=源带位图仿射映射+逐带明暗+脊线高光；
 * ψ>π/2 纸背=前页位图条带内水平镜像+透墨压暗（eink=素色灰面）。
 * 性能件（帧率目标稳 60）：ClipBuf 固定顶点缓冲/条带缓冲复用（stripPlan 写入复用
 * ArrayList，零每帧分配）；自适应条带步长（3/10px）+相邻带合并；saveLayerAlpha 整页
 * 离屏层已删——fade 走 paint alpha；Matrix 对象全部复用。
 *
 * 透明洞模型不变：盖层只画纸相关内容，未覆盖处透出 WebView 实时新页；settle 在
 * lock 时即发、web 无动画切页。跨章 hold、edge 章缘阻尼同前。eink=零光影零渐变。
 */
class CurlPageView(context: Context) : View(context) {

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val backPaint = Paint()
    private val shadowPaint = Paint()
    private val camera = Camera()
    private val camMatrix = Matrix()
    private val bandPath = Path()
    private val flatPath = Path()
    private val shadowPath = Path()
    private val pageRectF = RectF()
    private val clipBuf = ClipBuf()
    private val strips = ArrayList<CurlStrip>(64)
    /** dir=-1 反镜像矩阵（抵消画布镜像，保位图正字；dir=1=单位矩阵） */
    private val bmpMatrix = Matrix()
    /** 纸背镜像：bmpMatrix 前置「绕条带中点的水平镜像」（透墨=同纸位镜像内容） */
    private val backMatrix = Matrix()
    private val backMirror = Matrix()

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
    /** 卷页输入（批⑩R8）：锚角 A（锁定时冻结）+当前手指 F（归一坐标）+水平进度 p+扭转角 β */
    private var ax = 0f
    private var ay = 0f
    private var fx = 0f
    private var fy = 0f
    private var progP = 0f
    private var betaDeg = 0f
    /** 终态渐出（完成动画尾段 alpha 收零=撤层零跳变） */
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

    /** 卷页驱动更新（批⑩R8：A/F/p/β——直线折线 c0/v̂/d 输入随 R7 退役） */
    fun updateCurl(
        mode: Mode,
        dir: Int,
        ax: Float,
        ay: Float,
        fx: Float,
        fy: Float,
        p: Float,
        betaDeg: Float,
        fade: Float = 1f,
    ) {
        this.mode = mode
        this.dir = dir
        this.ax = ax
        this.ay = ay
        this.fx = fx
        this.fy = fy
        this.progP = max(0f, min(1f, p))
        this.betaDeg = betaDeg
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

    // ══ page 模式：对角折线卷页引擎（批⑩R8 几何内核） ══

    private fun polyToPath(poly: ClipBuf, out: Path?): Path? {
        if (poly.n < 3) return null
        val p = out ?: return null
        p.reset()
        p.moveTo(poly.xy[0], poly.xy[1])
        var i = 1
        while (i < poly.n) {
            p.lineTo(poly.xy[2 * i], poly.xy[2 * i + 1])
            i++
        }
        p.close()
        return p
    }

    /** 纸背素色：bgColor × 亮度（0..1）——eink 纸背用 */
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
        val a = Pt(ax.coerceIn(0f, w), ay.coerceIn(0f, h))
        val f0 = Pt(fx.coerceIn(0f, w), fy.coerceIn(0f, h))
        val g = curlGeom(a, f0, w, h, progP)
        val fade255 = (fadeAlpha * 255).toInt().coerceIn(0, 255)
        paint.alpha = fade255
        backPaint.alpha = fade255
        shadowPaint.alpha = fade255

        canvas.save()
        canvas.translate(pageX, pageY)
        // dir=-1：画布镜像进归一坐标（书脊在左）；位图经 bmpMatrix 反镜像保正字
        if (dir == -1) {
            canvas.translate(w, 0f)
            canvas.scale(-1f, 1f)
            bmpMatrix.setScale(-1f, 1f)
            bmpMatrix.postTranslate(w, 0f)
        } else {
            bmpMatrix.reset()
        }

        if (g.d < 1f) {
            // 平铺帧（未起卷）：整页原样
            if (bmp != null) canvas.drawBitmap(bmp, bmpMatrix, paint)
            else {
                backPaint.color = bgColor
                canvas.drawRect(pageRectF, backPaint)
            }
            canvas.restore()
            return
        }

        val angRad = atan2(g.v.y.toDouble(), g.v.x.toDouble()).toFloat()
        val angDeg = Math.toDegrees(angRad.toDouble()).toFloat()
        val oversize = w + h // 变换系填充矩形尺寸（clip 已限界，超画无害）

        // ── ① 掀页落影带（未旋转帧：落在底页实时新页上；随 p 渐深）──
        if (!einkMode) {
            val shadowW = w * CURL_SHADOW_W
            val shadowAlpha = (min(0.38f, 0.15f + g.p * 0.3f) * 255).toInt()
            if (shadowAlpha > 3 && clipPageBand(g, w, h, 0f, shadowW, clipBuf)) {
                polyToPath(clipBuf, shadowPath)?.let { sp ->
                    shadowPaint.shader = LinearGradient(
                        g.f.x, g.f.y, g.f.x + g.v.x * shadowW, g.f.y + g.v.y * shadowW,
                        shadowAlpha.shl(24), Color.TRANSPARENT, Shader.TileMode.CLAMP
                    )
                    canvas.save()
                    canvas.clipPath(sp)
                    canvas.drawRect(pageRectF, shadowPaint)
                    canvas.restore()
                    shadowPaint.shader = null
                }
            }
        }

        // ── ② 平铺侧绕书脊刚体扭转（整页含卷曲一并抬升——折线处零接缝）──
        val tilt = -betaDeg * dirSign()
        if (tilt != 0f) {
            camera.save()
            camera.rotateY(tilt)
            camera.getMatrix(camMatrix)
            camera.restore()
            // 枢轴=归一坐标书脊线 (0, h/2)（画布已镜像，dir 自动适配）
            camMatrix.preTranslate(0f, -h / 2f)
            camMatrix.postTranslate(0f, h / 2f)
            canvas.concat(camMatrix)
        }

        // ── ③ 平铺侧（(X−F)·v̂ ≤ 0）：位图按半平面裁剪 + 书脊装订暗渐变 ──
        if (clipPageBand(g, w, h, -Float.MAX_VALUE, 0f, clipBuf)) {
            polyToPath(clipBuf, flatPath)?.let { fp ->
                canvas.save()
                canvas.clipPath(fp)
                if (bmp != null) canvas.drawBitmap(bmp, bmpMatrix, paint)
                else {
                    backPaint.color = bgColor
                    canvas.drawRect(pageRectF, backPaint)
                }
                if (!einkMode) {
                    backPaint.shader = LinearGradient(
                        0f, 0f, w * CURL_SPINE_BIND_W, 0f,
                        0x26000000, Color.TRANSPARENT, Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(pageRectF, backPaint)
                    backPaint.shader = null
                }
                canvas.restore()
            }
        }

        // ── ④ 条带 σ 降序（翻折面盖住卷起面）──
        stripPlan(g, CURL_STRIP_PX, einkMode, strips)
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
            if (!clipPageBand(g, w, h, -bE, -aE, clipBuf)) continue
            polyToPath(clipBuf, bandPath)?.let { bp ->
                canvas.save()
                canvas.clipPath(bp)
                canvas.translate(g.f.x, g.f.y)
                canvas.rotate(-angDeg)
                canvas.scale(k, 1f)
                canvas.translate(tx, 0f)
                if (st.psi <= PI_F / 2f) {
                    // 正面：源带位图（翻折前仅正面条带画位图）
                    if (bmp != null) canvas.drawBitmap(bmp, bmpMatrix, paint)
                    else {
                        backPaint.color = bgColor
                        canvas.drawRect(pageRectF, backPaint)
                    }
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
                    // 纸背（批⑩R8）：前页位图条带内水平镜像=透墨真纸背；eink=素色灰面
                    if (bmp != null && !einkMode) {
                        backMirror.setScale(-1f, 1f, (st.a + st.b) / 2f, 0f)
                        backMatrix.set(bmpMatrix)
                        backMatrix.preConcat(backMirror)
                        canvas.drawBitmap(bmp, backMatrix, paint)
                        // 透墨压暗：随条带明暗反向加深（迎光处浅、阴影处深）
                        val ink = ((1f - st.shade) * CURL_BACK_INK * 255f / (1f - CURL_SHADE_DEPTH)).toInt().coerceIn(0, 120)
                        backPaint.color = ink.shl(24)
                        canvas.drawRect(-oversize, -oversize, 2 * oversize, 2 * oversize, backPaint)
                    } else {
                        backPaint.color = paperBackColor(if (einkMode) 1f else st.shade)
                        canvas.drawRect(-oversize, -oversize, 2 * oversize, 2 * oversize, backPaint)
                    }
                }
                canvas.restore()
            }
        }

        canvas.restore()
    }
}
