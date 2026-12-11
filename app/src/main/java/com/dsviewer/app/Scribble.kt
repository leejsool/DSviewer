package com.dsviewer.app

import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max

/**
 * 긁어 지우기: 펜으로 좌우든 위아래든 마구 긁은 획이 덮은 영역.
 * 긁은 왕복의 꺾인 점 셋씩 이은 삼각형(왕복 사이 빈틈)과 긁은 선 자체(굵기 + 여유)를 합친 것
 */
class ScribbleRegion private constructor(
    private val tris: FloatArray,
    private val line: Stroke,
    private val band: Float,
    /** 긁은 범위(상자 대각선, 쪽 좌표) */
    val extent: Float,
    /** 점만 한 긁기: 점을 비벼 찍은 것과 모양으로는 가를 수 없어서 [worthErasing]으로 아래 필기까지 보고 정한다 */
    val small: Boolean,
) {
    /** 긁은 선을 [band]만큼 부풀려 감싼 상자: 왼쪽 · 위 · 오른쪽 · 아래 */
    private val left: Float
    private val top: Float
    private val right: Float
    private val bottom: Float

    init {
        var l = line.x(0); var t = line.y(0); var r = l; var b = t
        for (i in 1 until line.count) {
            l = minOf(l, line.x(i)); r = maxOf(r, line.x(i))
            t = minOf(t, line.y(i)); b = maxOf(b, line.y(i))
        }
        left = l - band; top = t - band; right = r + band; bottom = b + band
    }

    /** (x, y)에서 반지름 m인 원이 영역에 닿는지 */
    fun contains(x: Float, y: Float, m: Float): Boolean {
        if (x < left - m || x > right + m || y < top - m || y > bottom + m) return false
        val m2 = m * m
        for (t in tris.indices step 6) {
            val ax = tris[t]; val ay = tris[t + 1]
            val bx = tris[t + 2]; val by = tris[t + 3]
            val cx = tris[t + 4]; val cy = tris[t + 5]
            if (inTriangle(x, y, ax, ay, bx, by, cx, cy)) return true
            if (m > 0f && (segDist2(x, y, ax, ay, bx, by) <= m2 || segDist2(x, y, bx, by, cx, cy) <= m2 ||
                    segDist2(x, y, cx, cy, ax, ay) <= m2)) return true
        }
        val rr = band + m
        val rr2 = rr * rr
        for (i in 1 until line.count) {
            if (segDist2(x, y, line.x(i - 1), line.y(i - 1), line.x(i), line.y(i)) <= rr2) return true
        }
        return false
    }

    /**
     * 이 긁기로 정말 지울지. [targets]는 긁은 자리에 닿은 필기마다 (지워지는 길이의 비율, 그 필기의 크기(상자 대각선)).
     * 큰 긁기는 늘 지운다. 점만 한 긁기는 아래 필기 하나를 반 넘게 지우고 그 필기가 긁은 범위보다 넉넉히 작을 때만 지운다:
     * 선·도형 위나 꼭짓점에 점을 비벼 찍으면 긴 선을 몇 번 가로질러 긁기처럼 보이지만 지워지는 것은 선의 작은 토막뿐이고,
     * 찍어 둔 점 위에 다시 비벼 찍으면 아래 점이 긁은 범위만 하다. 작은 점·티끌을 긁어 지우면 긁은 범위가 그보다 넓다
     */
    fun worthErasing(targets: List<Pair<Float, Float>>): Boolean =
        !small || targets.any { (frac, size) -> frac >= MOSTLY_ERASED && size <= TARGET_RATIO * extent }

    companion object {
        /** 적어도 이만큼 오가야 긁기로 본다 */
        private const val MIN_PASSES = 4
        /** 한 번이라도 오간 길이의 가운데값보다 이만큼 넘게 길게 그었으면 (점을 찍고 이어서 선을 그은 것) 긁기가 아니다 */
        private const val LONG_PASS = 3f
        /** 긁은 범위가 이보다 작으면(dp, 또는 펜 굵기의 배수) 점만 한 긁기 */
        private const val SMALL_EXTENT_DP = 28f
        private const val SMALL_EXTENT_WIDTHS = 12f
        /** 점만 한 긁기로 지우려면: 아래 필기가 이만큼 넘게 지워지고, 그 크기가 긁은 범위의 이만큼 안이어야 */
        private const val MOSTLY_ERASED = 0.5f
        private const val TARGET_RATIO = 0.6f
        /** 한 번 오갈 때 옆으로 밀려 가는 거리가 오간 길이의 이만큼보다 크면 글자('m' 같은)일 수 있어 왕복이 더 많아야 한다 */
        private const val MAX_DRIFT = 0.1f
        private const val MIN_PASSES_DRIFTING = 7
        /** 이어진 두 번이 이만큼 (코사인) 정반대여야 (약 127°보다 크게 되돌아감) */
        private const val REVERSE_COS = -0.6f
        /** 이어진 두 번의 길이가 짧은 쪽이 긴 쪽의 이만큼은 되어야 */
        private const val MIN_RATIO = 0.4f
        /** 한 번 오가는 길이가 곧은 거리의 이만큼보다 길면 (동그라미처럼 돈 것) 긁기가 아니다 */
        private const val MAX_BEND = 1.4f
        /** 한 번 오가는 곧은 거리(가운데값)가 적어도 이만큼(dp) 되어야. 이보다 작은 맴돌기는 점 */
        private const val MIN_CHORD_DP = 8f
        /** 긁은 획이 덮은 상자의 대각선이 적어도 이만큼(dp) 되어야 */
        private const val MIN_EXTENT_DP = 14f
        /** 같은 기준을 펜 굵기의 배수로도 (굵은 펜으로 점을 비벼 찍은 것은 굵기의 몇 배 안에 든다) */
        private const val MIN_CHORD_WIDTHS = 3f
        private const val MIN_EXTENT_WIDTHS = 8f

        /**
         * 획이 마구 긁은 모양이면 그 영역, 아니면 null. [unit]은 1dp가 쪽 좌표로 얼마인지.
         * 꺾인 각도 대신 '앞으로 간 만큼에서 얼마나 되돌아왔는지'로 왕복을 센다.
         * 넓게 긁어 한 번 긋는 선이 활처럼 휘거나 끝에서 둥글게 돌아도 한 번으로 센다
         */
        fun detect(st: Stroke, unit: Float): ScribbleRegion? {
            if (st.count < 8) return null
            val minStart = 3f * unit
            // 되돌아간 점(한 번 오간 끝)들
            val turns = ArrayList<Int>()
            var s = 0       // 이번에 긋기 시작한 점
            var e = -1      // 이번에 가장 멀리 간 점 (아직 방향이 없으면 -1)
            for (i in 1 until st.count) {
                val x = st.x(i)
                val y = st.y(i)
                if (e < 0) {
                    if (hypot(x - st.x(s), y - st.y(s)) >= minStart) e = i
                    continue
                }
                val ex = st.x(e) - st.x(s)
                val ey = st.y(e) - st.y(s)
                val far = hypot(ex, ey)
                // 시작점에서 가장 먼 점 쪽으로 지금 점이 얼마나 갔는지 (방향은 먼 점을 따라가 휜 선도 됨)
                val along = ((x - st.x(s)) * ex + (y - st.y(s)) * ey) / far
                if (along >= far) {
                    e = i
                } else if (far - along > max(3f * unit, 0.3f * far)) {
                    // 간 길의 30% 넘게 되돌아왔다: 한 번 오감
                    turns.add(e)
                    s = e
                    e = if (hypot(x - st.x(s), y - st.y(s)) >= minStart) i else -1
                }
            }
            if (turns.size < MIN_PASSES) return null
            val pts = ArrayList<Int>().apply { add(0); addAll(turns) }
            // 오간 길마다: 곧은 방향, 곧은 거리, 휨(지나간 길이 / 곧은 거리)
            val n = pts.size - 1
            val vx = FloatArray(n)
            val vy = FloatArray(n)
            val chords = FloatArray(n)
            val bends = FloatArray(n)
            for (k in 0 until n) {
                val a = pts[k]
                val b = pts[k + 1]
                vx[k] = st.x(b) - st.x(a)
                vy[k] = st.y(b) - st.y(a)
                chords[k] = hypot(vx[k], vy[k])
                var path = 0f
                for (i in a + 1..b) path += hypot(st.x(i) - st.x(i - 1), st.y(i) - st.y(i - 1))
                bends[k] = if (chords[k] > 0f) path / chords[k] else 99f
            }
            // 점을 콕콕 찍은 것은 긁기가 아니다 (점 찍다 손이 떨리거나 작게 맴돈 것까지 거른다).
            // 전자칠판처럼 큰 화면에서는 굵은 펜으로 점을 비벼 크게 찍는데, dp만으로는 그것이 긁기만큼 커 보인다.
            // 점은 펜 굵기의 몇 배를 넘지 못하므로 크기를 펜 굵기와도 견준다
            val medianChord = chords.sorted()[n / 2]
            if (medianChord < max(MIN_CHORD_DP * unit, MIN_CHORD_WIDTHS * st.width)) return null
            // 점을 찍고 떼지 않은 채 선분을 긋고 (다시 점을 찍은) 획: 점에서 비빈 부분만 보면 긁기 같지만 따로 길게 그은 부분이 있다.
            // 긁기는 처음부터 끝까지 비슷한 폭으로 오가므로, 처음 한 번·중간·마지막 되돌아온 뒤 어디서든 훨씬 길게 그었으면 긁기가 아니다
            var longest = chords.max()
            val lastTurn = turns.last()
            for (i in lastTurn + 1 until st.count) {
                longest = max(longest, hypot(st.x(i) - st.x(lastTurn), st.y(i) - st.y(lastTurn)))
            }
            if (longest > LONG_PASS * medianChord) return null
            // 오가는 방향과 수직으로 한 번 오갈 때마다 얼마나 옆으로 밀려 가나: 긁기는 같은 자리를 빽빽이 오가지만
            // 영문 'm'·'w'처럼 위아래로 오르내리며 옆으로 나아가는 글자는 한 번 오갈 때마다 꽤 밀려 간다.
            // 많이 밀려 가는데 왕복이 적으면 (글자 하나) 긁기가 아니다
            var axX = 0f
            var axY = 0f
            for (k in 0 until n) {
                val sign = if (k % 2 == 0) 1f else -1f
                axX += vx[k] * sign
                axY += vy[k] * sign
            }
            val axLen = hypot(axX, axY)
            if (axLen > 0f) {
                var lo = Float.MAX_VALUE
                var hi = -Float.MAX_VALUE
                for (idx in pts) {
                    val side = (-axY * st.x(idx) + axX * st.y(idx)) / axLen
                    lo = minOf(lo, side); hi = maxOf(hi, side)
                }
                if ((hi - lo) / n > MAX_DRIFT * medianChord && turns.size < MIN_PASSES_DRIFTING) return null
            }
            var l = st.x(0); var r = l; var t = st.y(0); var b = t
            for (i in 1 until st.count) {
                l = minOf(l, st.x(i)); r = maxOf(r, st.x(i))
                t = minOf(t, st.y(i)); b = maxOf(b, st.y(i))
            }
            val extent = hypot(r - l, b - t)
            if (extent < max(MIN_EXTENT_DP * unit, MIN_EXTENT_WIDTHS * st.width)) return null
            // 긁기는 거의 같은 자리를 비슷한 길이로 정반대로 오간다. 이어진 두 번이 그런지 센다
            // (한 획으로 이어 쓴 글자 'ㅗㅇ'·동그라미 치기는 방향·길이가 들쭉날쭉하다)
            var good = 0
            for (k in 1 until n) {
                val cos = (vx[k] * vx[k - 1] + vy[k] * vy[k - 1]) / (chords[k] * chords[k - 1])
                val ratio = minOf(chords[k], chords[k - 1]) / maxOf(chords[k], chords[k - 1])
                if (cos < REVERSE_COS && ratio >= MIN_RATIO && bends[k] <= MAX_BEND && bends[k - 1] <= MAX_BEND) good++
            }
            if (good < MIN_PASSES - 1 || good < (n - 1) * 0.75f) return null
            pts.add(st.count - 1)
            val tris = FloatArray((pts.size - 2) * 6)
            for (k in 0 until pts.size - 2) {
                for (j in 0..2) {
                    tris[k * 6 + j * 2] = st.x(pts[k + j])
                    tris[k * 6 + j * 2 + 1] = st.y(pts[k + j])
                }
            }
            val small = extent < max(SMALL_EXTENT_DP * unit, SMALL_EXTENT_WIDTHS * st.width)
            return ScribbleRegion(tris, st, st.halfWidth + 1.5f * unit, extent, small)
        }

        /** 획이 차지하는 상자의 대각선 */
        fun span(s: Stroke): Float {
            if (s.count == 0) return 0f
            var l = s.x(0); var r = l; var t = s.y(0); var b = t
            for (i in 1 until s.count) {
                l = minOf(l, s.x(i)); r = maxOf(r, s.x(i))
                t = minOf(t, s.y(i)); b = maxOf(b, s.y(i))
            }
            return hypot(r - l, b - t)
        }

        private fun inTriangle(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float): Boolean {
            val d1 = (px - bx) * (ay - by) - (ax - bx) * (py - by)
            val d2 = (px - cx) * (by - cy) - (bx - cx) * (py - cy)
            val d3 = (px - ax) * (cy - ay) - (cx - ax) * (py - ay)
            val neg = d1 < 0 || d2 < 0 || d3 < 0
            val pos = d1 > 0 || d2 > 0 || d3 > 0
            return !(neg && pos)
        }

        private fun segDist2(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
            val vx = bx - ax
            val vy = by - ay
            val len2 = vx * vx + vy * vy
            val t = if (len2 == 0f) 0f else (((px - ax) * vx + (py - ay) * vy) / len2).coerceIn(0f, 1f)
            val dx = px - (ax + t * vx)
            val dy = py - (ay + t * vy)
            return dx * dx + dy * dy
        }
    }
}

/**
 * 획에서 [inside]인 부분을 [step] 간격으로 따라가며 잘라 낸 나머지 조각들.
 * 잘린 곳이 없으면 null, 모두 잘렸으면 빈 목록 (영역 지우개의 [Stroke.cut]과 같은 규칙)
 */
fun Stroke.cutWhere(step: Float, inside: (Float, Float) -> Boolean): List<Stroke>? {
    val pieces = ArrayList<Stroke>()
    var cur: Stroke? = null
    var hit = false
    fun sample(px: Float, py: Float, pp: Float) {
        if (inside(px, py)) {
            hit = true
            cur?.let { if (it.count >= 2 && it.length() >= max(0.5f, width * 0.3f)) pieces.add(it) }
            cur = null
        } else {
            (cur ?: Stroke(tool, color, width, dashed, pen).also { it.tape = tape; cur = it }).add(px, py, pp)
        }
    }
    sample(x(0), y(0), p(0))
    for (i in 1 until count) {
        val n = max(1, ceil(hypot(x(i) - x(i - 1), y(i) - y(i - 1)) / step).toInt())
        for (k in 1..n) {
            val f = k.toFloat() / n
            sample(x(i - 1) + (x(i) - x(i - 1)) * f, y(i - 1) + (y(i) - y(i - 1)) * f, p(i - 1) + (p(i) - p(i - 1)) * f)
        }
    }
    cur?.let { if (it.count >= 2 && it.length() >= max(0.5f, width * 0.3f)) pieces.add(it) }
    return if (hit) pieces else null
}

/** 긁고 남은 조각이 이보다 짧으면(dp) 덜 지워진 부스러기 후보 */
private const val STRAY_LEN_DP = 12f
/** 부스러기는 다른 필기와 이만큼(dp) 떨어져 있어야 */
private const val STRAY_GAP_DP = 8f

/**
 * 긁고 남은 조각 [pieces] 가운데 덜 지워진 부스러기: 짧고(양이 적고) 다른 필기 [others]·다른 조각과 떨어져 있는 것.
 * 이웃 글씨에 붙어 있거나 길게 남은 것은 부스러기가 아니다. [unit]은 1dp가 쪽 좌표로 얼마인지
 */
fun strayPieces(pieces: List<Stroke>, others: List<Stroke>, unit: Float): Set<Stroke> {
    val cand = pieces.filter { it.count >= 2 && it.length() < STRAY_LEN_DP * unit }
    if (cand.isEmpty()) return emptySet()
    val gap = STRAY_GAP_DP * unit
    val out = HashSet<Stroke>()
    for (c in cand) {
        var l = c.x(0); var r = l; var t = c.y(0); var b = t
        for (i in 1 until c.count) {
            l = minOf(l, c.x(i)); r = maxOf(r, c.x(i))
            t = minOf(t, c.y(i)); b = maxOf(b, c.y(i))
        }
        val reach = gap + c.halfWidth
        var near = false
        for (o in others.asSequence() + pieces.asSequence().filter { it !== c }) {
            if (o.count < 1) continue
            val rr = reach + o.halfWidth
            val rr2 = rr * rr
            var ol = o.x(0); var oR = ol; var ot = o.y(0); var ob = ot
            for (i in 1 until o.count) {
                ol = minOf(ol, o.x(i)); oR = maxOf(oR, o.x(i))
                ot = minOf(ot, o.y(i)); ob = maxOf(ob, o.y(i))
            }
            if (ol > r + rr || oR < l - rr || ot > b + rr || ob < t - rr) continue
            for (i in 0 until c.count) {
                val px = c.x(i); val py = c.y(i)
                if (o.count == 1) {
                    if ((px - o.x(0)).let { it * it } + (py - o.y(0)).let { it * it } <= rr2) { near = true; break }
                } else for (j in 1 until o.count) {
                    if (segDist2(px, py, o.x(j - 1), o.y(j - 1), o.x(j), o.y(j)) <= rr2) { near = true; break }
                }
                if (near) break
            }
            if (near) break
        }
        if (!near) out.add(c)
    }
    return out
}

private fun segDist2(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
    val vx = bx - ax
    val vy = by - ay
    val len2 = vx * vx + vy * vy
    val t = if (len2 == 0f) 0f else (((px - ax) * vx + (py - ay) * vy) / len2).coerceIn(0f, 1f)
    val dx = px - (ax + t * vx)
    val dy = py - (ay + t * vy)
    return dx * dx + dy * dy
}

/** 두 획이 서로 가로지르는 횟수 ([limit]에 이르면 그만 셈) */
fun crossings(a: Stroke, b: Stroke, limit: Int): Int {
    var n = 0
    for (i in 1 until a.count) {
        val ax = a.x(i - 1); val ay = a.y(i - 1); val bx = a.x(i); val by = a.y(i)
        for (j in 1 until b.count) {
            val cx = b.x(j - 1); val cy = b.y(j - 1); val dx = b.x(j); val dy = b.y(j)
            val d1 = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
            val d2 = (bx - ax) * (dy - ay) - (by - ay) * (dx - ax)
            if ((d1 > 0f) == (d2 > 0f)) continue
            val d3 = (dx - cx) * (ay - cy) - (dy - cy) * (ax - cx)
            val d4 = (dx - cx) * (by - cy) - (dy - cy) * (bx - cx)
            if ((d3 > 0f) == (d4 > 0f)) continue
            if (++n >= limit) return n
        }
    }
    return n
}
