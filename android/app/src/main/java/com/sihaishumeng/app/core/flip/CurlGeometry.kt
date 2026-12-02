package com.sihaishumeng.app.core.flip

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * 批⑩R8（M399）对角折线卷页几何——Harism 式重做（站主实测批⑩R7 圆柱引擎「跟手感差/
 * 回弹与翻页动画生硬/卡顿掉帧」，拍板重写为起点/番茄同款：对角折线+整页绕书脊扭转）。
 *
 * 模型（归一坐标：页面矩形 (0,0)-(w,h)，书脊恒在左缘 x=0——dir=-1 由画布镜像负责）：
 * - 折线恒过当前手指 F 与书脊侧锚角 A（锁定时冻结；A=(0, F.y<h/2 ? h : 0)——与手指
 *   竖直半区对角，右上指→锚左下=长对角折线=大卷曲区，Harism 经典形态）；
 * - t̂=unit(F−A)；v̂=perp(t̂) 取指向书脊侧（x<0）的那一支——逐例推导（角部捏起/边中
 *   抓取/上下半区）皆正确指向被抓起的纸区（P=(0,F.y) 判据等价于 v̂.x<0，恒非退化）；
 * - 卷曲纸长 Lc=max(0, 页四角沿 v̂ 到折线的最大投影)——折线外全部纸长**全量卷起**
 *   （Harism 语义：小拖即大卷=页面即时响应，跟手感来源）；纸长守恒 d=Rφ+ℓ 与
 *   「指尖落折线」联立解卷角（[π/2,π] 二分 16 次，确定性）；条带映射 s(σ)/
 *   |cosψ| 透视缩短/逐带明暗全保留；
 * - 平铺侧绕书脊刚体扭转 β=FlipDynamics.FLAT_TILT_MAX_DEG×p（p=手指向书脊的水平
 *   进度 0..1，controller 计算）——整页含卷曲一并绕书脊抬升（刚性旋转=折线处零接缝，
 *   几何物理自洽）；
 * - 判阈/动画在 p 域（松手 p>0.18 或快甩=完成；完成动画=F 沿 F→A 扫向锚角〔折线绕
 *   A 旋转扫过全页〕；回弹=F 沿 +t̂ 滑出自由页缘〔Lc→0 页面展平〕）。
 * 纯函数零依赖、KMP 门保持。
 */

data class Pt(val x: Float, val y: Float)

/** 圆柱半径：下限 ×页宽（小拖=紧卷出角）~上限 ×页宽（拖远=大圆弧=更柔） */
const val CURL_R_MIN_W = 0.05f
const val CURL_R_BASE_W = 0.34f
/** 半径随剥距的指数（<1=起步快长后收敛） */
const val CURL_R_GROWTH = 0.6f
const val CURL_R_MAX_W = 0.16f
/** 条带基步长（px）；曲率大处（|cosψ|<0.25）加密到 CURL_STRIP_PX_FINE；eink 恒 EINK 档 */
const val CURL_STRIP_PX = 10f
const val CURL_STRIP_PX_FINE = 3f
const val CURL_STRIP_PX_EINK = 8f
/** 条带搭缝（相邻条带各让半缝防发丝缝） */
const val CURL_SEAM_PX = 0.5f
/** 翻背面（纸背）最亮处亮度（素色纸背迎光） */
const val CURL_BACK_LIFT = 0.78f
/** 正面卷面最大压暗（ψ=π/2 脊线处最暗） */
const val CURL_SHADE_DEPTH = 0.32f
/** 脊线高光带 ψ 区间与峰值 α */
const val CURL_SPINE_LO = 0.18f
const val CURL_SPINE_HI = 0.35f
const val CURL_SPINE_A = 0.06f
/** 掀页落影带宽 ×页宽（落在底页上、折线卷起侧；随 p 渐深） */
const val CURL_SHADOW_W = 0.25f
/** 纸背透墨压暗峰值（前页位图镜像上的黑 overlay 最大 α） */
const val CURL_BACK_INK = 0.42f
/** 书脊装订感暗渐变带宽 ×页宽 */
const val CURL_SPINE_BIND_W = 0.05f

const val PI_F = PI.toFloat()

private fun clamp01(v: Float): Float = if (v < 0f) 0f else if (v > 1f) 1f else v

/** 单位化（零向量回 (1,0)——退化防御） */
fun unitPt(p: Pt): Pt {
    val l = hypot(p.x.toDouble(), p.y.toDouble()).toFloat()
    if (l < 1e-6f) return Pt(1f, 0f)
    return Pt(p.x / l, p.y / l)
}

/**
 * 折线基底：t̂=unit(F−A)（折线方向）；v̂=perp(t̂) 指向书脊侧（x<0）。
 * 判据推导：被抓起纸区在折线的 (P−F) 侧，P=(0,F.y)（书脊上手指同高点）恒在抓取侧——
 * (P−F)=(−w,0) 恒水平，v̂.x<0 即等价判据；A 取对半区角后 F.y≠A.y 恒成立 ⇒ t.y≠0 ⇒
 * v̂ 两候选 x 分量一正一负，恒非退化。
 */
fun foldBasis(a: Pt, f: Pt): Pair<Pt, Pt> {
    val t = unitPt(Pt(f.x - a.x, f.y - a.y))
    var vx = -t.y
    var vy = t.x
    if (vx > 0f) {
        vx = t.y
        vy = -t.x
    }
    return t to Pt(vx, vy)
}

/** 卷曲纸长：页四角沿 v̂ 到折线的最大投影（折线外全部纸长，全量卷起） */
fun curlLength(f: Pt, v: Pt, w: Float, h: Float): Float {
    var m = 0f
    var i = 0
    val cx = floatArrayOf(0f, w, w, 0f)
    val cy = floatArrayOf(0f, 0f, h, h)
    while (i < 4) {
        val proj = (cx[i] - f.x) * v.x + (cy[i] - f.y) * v.y
        if (proj > m) m = proj
        i++
    }
    return max(0f, m)
}

/** 圆柱半径 R(d)：R_BASE·(d/W)^GROWTH 夹在 [R_MIN, R_MAX]×W（小拖紧卷→拖远放宽） */
fun curlRadius(d: Float, w: Float): Float {
    val dw = if (w > 1f) d / w else d
    val r = CURL_R_BASE_W * w * max(0f, dw).pow(CURL_R_GROWTH)
    return min(CURL_R_MAX_W * w, max(CURL_R_MIN_W * w, r))
}

/**
 * 卷角解（纸长守恒 + 指尖落折线）：
 * - d ≤ Rπ：纸全贴弧上（φ=d/R、切线段 ℓ=0）；
 * - d > Rπ：g(φ)=R·sinφ+(d−Rφ)·cosφ 在 [π/2,π] 恰一根（g(π/2)=R>0>g(π)=Rπ−d），
 *   二分 16 次（区间 <1e-4 rad，确定性）。
 */
fun solveWrap(d: Float, r: Float): Pair<Float, Float> {
    if (d <= r * PI_F) return d / r to 0f
    var lo = PI_F / 2f
    var hi = PI_F
    for (i in 0 until 16) {
        val mid = (lo + hi) / 2f
        val g = r * sin(mid) + (d - r * mid) * cos(mid)
        if (g > 0f) lo = mid else hi = mid
    }
    val phi = (lo + hi) / 2f
    return phi to (d - r * phi)
}

/** 卷曲几何（归一坐标；f=当前手指、a=锁定锚角；p=0..1 水平进度〔阴影/扭转用〕） */
class CurlGeom(
    val a: Pt,
    val f: Pt,
    /** 单位剥起方向（指向书脊侧；剥起侧=折线的 (X−F)·v̂≥0 半平面） */
    val v: Pt,
    /** 单位折线方向=perp(v) */
    val t: Pt,
    /** 卷曲纸长（σ 定义域上界，px） */
    val d: Float,
    /** 进度 0..1（controller 计算的水平进度） */
    val p: Float,
    /** 圆柱半径 px */
    val r: Float,
    /** 卷角（弧度） */
    val phi: Float,
    /** 切线段长 ℓ（过顶后纸的平伸段；未过顶恒 0） */
    val straight: Float,
)

/** 核心几何（a/f 归一坐标；d 由折线外纸长全量确定） */
fun curlGeom(a: Pt, f: Pt, w: Float, h: Float, p: Float): CurlGeom {
    val (t, v) = foldBasis(a, f)
    val dd = curlLength(f, v, w, h)
    val r = curlRadius(dd, max(1f, w))
    val (phi, straight) = solveWrap(dd, r)
    return CurlGeom(a = a, f = f, v = v, t = t, d = dd, p = clamp01(p), r = r, phi = phi, straight = straight)
}

/** 条带屏幕位移（旋转系 x 轴=v̂）：s(0)=0（折线不动点）；ψ 过 π/2 后翻折回来（负号=卷起侧） */
fun stripOffset(g: CurlGeom, sigma: Float): Float {
    val psi = min(sigma / g.r, g.phi)
    return -g.r * sin(psi) - max(0f, sigma - g.r * g.phi) * cos(g.phi)
}

/** 条带宽度压缩 |cosψ|（卷面透视缩短；<0.02 的条带可跳过=亚像素合并） */
fun stripForeshorten(g: CurlGeom, sigma: Float): Float {
    val psi = min(sigma / g.r, g.phi)
    return abs(cos(psi))
}

/**
 * 条带亮度 0..1：ψ≤π/2 正面从 1 压暗到 1−DEPTH（脊线最暗）；ψ>π/2 纸背从 1−DEPTH
 * 连续过渡抬到 BACK_LIFT（翻背面迎光）。两支在 ψ=π/2 处值相等（连续）。
 */
fun stripShade(g: CurlGeom, sigma: Float): Float {
    val psi = min(sigma / g.r, g.phi)
    if (psi <= PI_F / 2f) return 1f - CURL_SHADE_DEPTH * (1f - cos(psi))
    val q = clamp01((psi - PI_F / 2f) / (PI_F / 2f))
    val e = q * q * (3f - 2f * q) // smoothstep
    return 1f - CURL_SHADE_DEPTH + (CURL_BACK_LIFT - (1f - CURL_SHADE_DEPTH)) * e
}

/** 一条条带（画家 σ 降序绘制保证翻折面盖住卷起面）；b/sb/shade/psi 可变=相邻合并原地扩） */
class CurlStrip(
    /** 纸面弧长区间 [a,b]（距折线） */
    val a: Float,
    var b: Float,
    /** 旋转系目的 x 区间（s(b)~s(a)；翻折后顺序反转由 painter min/max 自理） */
    val sa: Float,
    var sb: Float,
    /** 区间中点亮度 */
    var shade: Float,
    /** 区间中点 ψ（脊线高光带判定用） */
    var psi: Float,
    /** 亚像素带（|Δs|<0.02）跳过 */
    val skip: Boolean,
)

/**
 * 条带清单（写入调用方缓冲=零每帧分配；批⑩R8 性能件）：自适应步长——|cosψ|<0.25
 * （曲率大处）加密到 FINE 档，否则基步长；相邻带合并（同面、斜率比差 <2%、明暗差
 * <0.03 扩当前带）——典型 ≤30 带。
 */
fun stripPlan(g: CurlGeom, stripPx: Float, eink: Boolean, out: ArrayList<CurlStrip>) {
    out.clear()
    val stepBase = if (eink) CURL_STRIP_PX_EINK else max(2f, stripPx)
    var a = 0f
    while (a < g.d - 0.5f) {
        val fores = stripForeshorten(g, a)
        val step = if (!eink && fores < 0.25f) CURL_STRIP_PX_FINE else stepBase
        val b = min(g.d, a + step)
        val sa = stripOffset(g, a)
        val sb = stripOffset(g, b)
        val mid = (a + b) / 2f
        val shade = stripShade(g, mid)
        val psi = min(mid / g.r, g.phi)
        val skip = abs(sb - sa) < 0.02f
        if (!skip && out.isNotEmpty()) {
            val last = out[out.size - 1]
            val sameSide = (last.psi <= PI_F / 2f) == (psi <= PI_F / 2f)
            val kOld = if (last.b - last.a > 1e-4f) (last.sb - last.sa) / (last.b - last.a) else 0f
            val kNew = if (b - a > 1e-4f) (sb - sa) / (b - a) else 0f
            if (sameSide && abs(kNew - kOld) < 0.02f * max(0.2f, abs(kOld)) && abs(shade - last.shade) < 0.03f) {
                last.b = b
                last.sb = sb
                val m2 = (last.a + b) / 2f
                last.shade = stripShade(g, m2)
                last.psi = min(m2 / g.r, g.phi)
                a = b
                continue
            }
        }
        out.add(CurlStrip(a = a, b = b, sa = sa, sb = sb, shade = shade, psi = psi, skip = skip))
        a = b
    }
}

/**
 * 裁剪多边形缓冲（批⑩R8 性能件：固定顶点缓冲，零每帧 ArrayList/Pt 分配）。
 * 页面矩形 ∩ 半平面带（[lo,hi] 沿 (X−F)·v̂）——Sutherland–Hodgman 对矩形按两条
 * 半平面依次裁；空=false。点序保持顺时针。凸四边形两次裁 ≤6 顶点（缓冲 8 有余）。
 */
class ClipBuf {
    val xy = FloatArray(16)
    var n = 0

    fun add(x: Float, y: Float) {
        xy[2 * n] = x
        xy[2 * n + 1] = y
        n++
    }
}

fun clipPageBand(g: CurlGeom, w: Float, h: Float, lo: Float, hi: Float, out: ClipBuf): Boolean {
    val scratch = ClipBuf()
    out.n = 0
    out.add(0f, 0f)
    out.add(w, 0f)
    out.add(w, h)
    out.add(0f, h)
    for (bi in 0..1) {
        val bound = if (bi == 0) lo else hi
        val isUpper = bi == 1
        scratch.n = 0
        for (i in 0 until out.n) {
            val ax = out.xy[2 * i]
            val ay = out.xy[2 * i + 1]
            val bx = out.xy[2 * ((i + 1) % out.n)]
            val by = out.xy[2 * ((i + 1) % out.n) + 1]
            val pa = (ax - g.f.x) * g.v.x + (ay - g.f.y) * g.v.y
            val pb = (bx - g.f.x) * g.v.x + (by - g.f.y) * g.v.y
            val ia = if (isUpper) pa <= bound else pa >= bound
            val ib = if (isUpper) pb <= bound else pb >= bound
            if (ia) scratch.add(ax, ay)
            if (ia != ib) {
                val denom = pb - pa
                if (abs(denom) > 1e-9f) {
                    val tt = (bound - pa) / denom
                    scratch.add(ax + (bx - ax) * tt, ay + (by - ay) * tt)
                }
            }
        }
        out.n = 0
        for (i in 0 until scratch.n) out.add(scratch.xy[2 * i], scratch.xy[2 * i + 1])
        if (out.n < 3) return false
    }
    return out.n >= 3
}
