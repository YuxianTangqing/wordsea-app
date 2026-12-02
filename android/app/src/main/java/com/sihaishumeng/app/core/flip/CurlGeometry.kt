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
 * 批⑩R7（M398）真圆柱卷页几何——web 仓 M342 `src/lib/flip-curl.ts` 直译（站主拍板
 * 「远不如起点/番茄，重做」；该几何当年因网页截图管线卡顿弃用，源码保留在 git 历史
 * a2f71120，本轮迁原生 Canvas：零依赖、纯函数、KMP 门保持）。
 *
 * 模型=iBooks 式圆柱卷曲：
 * - 折线（圆柱切线）恒过手指 F 且 ⊥ 拖向 v̂；v̂=行程向量 S→F 的平滑单位化（「按哪儿
 *   哪儿卷」由折线跟手指走直接涌现）；起手点 S 只当 peelFull 标尺锚；
 * - 纸长守恒 d=Rφ+ℓ 与「指尖落在折线上」（剥端屏幕投影 s(d)=0）联立解卷角 φ
 *   （[π/2,π] 二分 16 次，确定性无抖动）——拖多少卷多少；
 * - 条带映射 s(σ)=−R·sinψ−max(0,σ−Rφ)·cosφ（ψ=min(σ/R,φ)）：ψ 过 π/2 后 sinψ
 *   回落=纸翻折回来盖在平铺侧（素色纸背）；宽度压缩 |cosψ|=卷面透视缩短
 *   （连续采样=零棱角）；
 * - p=d/peelFull 仍是判阈/补间标尺（原生侧直接以 d 为动画量，θ 桥不搬——edge 模式
 *   的 θ 体系不受影响）。
 * 坐标系：页面（纸页矩形）局部坐标，原点左上、y 向下，单位 px。
 */

data class Pt(val x: Float, val y: Float)

/** 圆柱半径：下限 ×页宽（小拖=紧卷出角）~上限 ×页宽（拖远=大圆弧=更柔） */
const val CURL_R_MIN_W = 0.05f
const val CURL_R_BASE_W = 0.34f
/** 半径随剥距的指数（<1=起步快长后收敛） */
const val CURL_R_GROWTH = 0.6f
const val CURL_R_MAX_W = 0.16f
/** 条带宽（px；eink 档降密） */
const val CURL_STRIP_PX = 5f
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
/** 折线方向指数平滑权重（每事件向新方向混合的比例；1=不平滑） */
const val CURL_DIR_SMOOTH = 0.35f
/** 掀页落影带宽 ×页宽（落在底页上、折线平铺侧） */
const val CURL_SHADOW_W = 0.22f

const val PI_F = PI.toFloat()

private fun clamp01(v: Float): Float = if (v < 0f) 0f else if (v > 1f) 1f else v

/** 单位化（零向量回 (1,0)——退化防御） */
fun unitPt(p: Pt): Pt {
    val l = hypot(p.x.toDouble(), p.y.toDouble()).toFloat()
    if (l < 1e-6f) return Pt(1f, 0f)
    return Pt(p.x / l, p.y / l)
}

/**
 * 剥穿标尺：从起手点沿 v̂ 到页面四角的最大投影（剥到最远角=整页离台=p 1）。
 * 下限 0.2×页宽防病态小值（起手点恰在远角沿 v̂ 时仍给足行程）。
 */
fun peelFullOf(c0: Pt, v: Pt, w: Float, h: Float): Float {
    val vn = unitPt(v)
    var m = 0f
    val corners = arrayOf(Pt(0f, 0f), Pt(w, 0f), Pt(w, h), Pt(0f, h))
    for (k in corners) {
        val proj = (k.x - c0.x) * vn.x + (k.y - c0.y) * vn.y
        if (proj > m) m = proj
    }
    return max(m, w * 0.2f)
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

/** 卷曲几何（页面坐标；v 须单位向量，d≥0） */
class CurlGeom(
    /** 单位剥起方向（平滑后拖向；剥起侧=折线的 (X−F)·v̂<0 半平面） */
    val v: Pt,
    /** 单位折线方向=perp(v) */
    val t: Pt,
    /** 折线过点（当前手指/合成手指，页面坐标） */
    val f: Pt,
    /** 剥起纸长（σ 定义域上界，px） */
    val d: Float,
    /** 进度 0..1 = d/peelFull */
    val p: Float,
    /** 圆柱半径 px */
    val r: Float,
    /** 卷角（弧度） */
    val phi: Float,
    /** 切线段长 ℓ（过顶后纸的平伸段；未过顶恒 0） */
    val straight: Float,
    /** 剥穿标尺（锁定时冻结——判阈标尺与动画合成共用） */
    val peelFull: Float,
)

/** 核心几何（v 已单位化、d 已钳 ≥0；w=页宽〔半径标尺〕、peelFull=剥穿标尺〔锁定时冻结〕） */
fun curlGeom(c0: Pt, v: Pt, d: Float, w: Float, peelFull: Float): CurlGeom {
    val dd = max(0f, d)
    val r = curlRadius(dd, max(1f, w))
    val (phi, straight) = solveWrap(dd, r)
    return CurlGeom(
        v = v,
        t = Pt(-v.y, v.x),
        f = Pt(c0.x + v.x * dd, c0.y + v.y * dd),
        d = dd,
        p = clamp01(dd / max(1f, peelFull)),
        r = r,
        phi = phi,
        straight = straight,
        peelFull = peelFull,
    )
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

/** 一条条带（画家 σ 降序绘制保证翻折面盖住卷起面） */
class CurlStrip(
    /** 纸面弧长区间 [a,b]（距折线） */
    val a: Float,
    val b: Float,
    /** 旋转系目的 x 区间（s(b)~s(a)；翻折后顺序反转由 painter min/max 自理） */
    val sa: Float,
    val sb: Float,
    /** 区间中点亮度 */
    val shade: Float,
    /** 区间中点 ψ（脊线高光带判定用） */
    val psi: Float,
    /** 亚像素带（|Δs|<0.02）跳过 */
    val skip: Boolean,
)

/** 条带清单：σ 步进 stripPx、到 d 收口；相邻带共边（s 连续 ⇒ 缝=0，搭缝 painter 加） */
fun stripPlan(g: CurlGeom, stripPx: Float): List<CurlStrip> {
    val out = ArrayList<CurlStrip>()
    val step = max(2f, stripPx)
    val n = kotlin.math.ceil(g.d / step).toInt()
    for (i in 0 until n) {
        val a = i * step
        val b = min(g.d, a + step)
        val sa = stripOffset(g, a)
        val sb = stripOffset(g, b)
        val mid = (a + b) / 2f
        out.add(
            CurlStrip(
                a = a,
                b = b,
                sa = sa,
                sb = sb,
                shade = stripShade(g, mid),
                psi = min(mid / g.r, g.phi),
                skip = abs(sb - sa) < 0.02f,
            )
        )
    }
    return out
}

/**
 * 折线方向平滑：新行程方向按 CURL_DIR_SMOOTH 混入（指数平滑）再单位化——折线随手势
 * 弧线自然转动但无高频抖动。prev=null 首帧直通。
 */
fun smoothPeelDir(prev: Pt?, u: Pt): Pt {
    val nu = unitPt(u)
    if (prev == null) return nu
    val k = min(1f, max(0f, CURL_DIR_SMOOTH))
    return unitPt(Pt(prev.x * (1f - k) + nu.x * k, prev.y * (1f - k) + nu.y * k))
}

/** 程序翻页的起手角（缺省下角；tapY 上半=上角） */
fun autoCurlOrigin(dir: Int, tapY: Float, w: Float, h: Float): Pt {
    return Pt(if (dir == 1) w else 0f, if (tapY > h / 2f) h else 0f)
}

/** 程序翻页的起手拖向（斜向页心、水平分量占优的对角——点按卷角味） */
fun autoPeelDir(c0: Pt, w: Float, h: Float): Pt {
    var cx = w / 2f - c0.x
    val cy = h / 2f - c0.y
    val ax = abs(cx)
    val ay = abs(cy)
    if (ay > 1e-6f && ax < 1.15f * ay) cx = (if (cx < 0f) -1f else 1f) * 1.15f * ay
    return unitPt(Pt(cx, cy))
}

/**
 * 页面矩形 ∩ 半平面带（[lo,hi] 沿 (X−F)·v̂）：画家画平铺区（lo=0）与掀页落影带
 * （0..shadowW）的裁剪多边形。Sutherland–Hodgman 对矩形按两条半平面依次裁；
 * 空=返回 null。点序保持顺时针。
 */
fun clipPageBand(g: CurlGeom, w: Float, h: Float, lo: Float, hi: Float): List<Pt>? {
    val v = g.v
    val f = g.f
    var poly = listOf(Pt(0f, 0f), Pt(w, 0f), Pt(w, h), Pt(0f, h))
    for (bound in listOf(lo, hi)) {
        val isUpper = bound == hi
        val next = ArrayList<Pt>()
        fun proj(p: Pt): Float = (p.x - f.x) * v.x + (p.y - f.y) * v.y
        fun inside(p: Pt): Boolean = if (isUpper) proj(p) <= bound else proj(p) >= bound
        for (i in poly.indices) {
            val a = poly[i]
            val b = poly[(i + 1) % poly.size]
            val ia = inside(a)
            val ib = inside(b)
            if (ia) next.add(a)
            if (ia != ib) {
                val denom = (b.x - a.x) * v.x + (b.y - a.y) * v.y
                if (abs(denom) > 1e-9f) {
                    val tt = (bound - proj(a)) / denom
                    next.add(Pt(a.x + (b.x - a.x) * tt, a.y + (b.y - a.y) * tt))
                }
            }
        }
        poly = next
        if (poly.isEmpty()) return null
    }
    return if (poly.size >= 3) poly else null
}
