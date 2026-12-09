package com.zivperry.surround.cli

import java.util.Locale

/** A line through the plot area. */
internal class Curve(val x: DoubleArray, val y: DoubleArray)

/** A marker at one measured value. [hover] is what the reader sees when pointing at it. */
internal class Dot(val x: Double, val y: Double, val hover: String)

/** A thin reference line across the whole plot area: vertical at x = [at], or horizontal at y = [at]. */
internal class Rule(val at: Double, val vertical: Boolean, val hover: String, val label: String? = null)

/** One plot area. Several panels share the horizontal axis and are stacked. */
internal class Panel(
    val heading: String,
    val curves: List<Curve> = emptyList(),
    val dots: List<Dot> = emptyList(),
    val rules: List<Rule> = emptyList(),
)

internal class Axis(val label: String, val min: Double, val max: Double, val ticks: List<Double>, val digits: Int)

internal enum class KeyKind { CURVE, DOT, RULE }

/** One entry of the legend: the mark as drawn, and what it stands for. */
internal class Key(val kind: KeyKind, val label: String)

/**
 * A figure as an SVG file, drawn without a plotting library so that the same command gives the
 * same picture on any computer. The table that belongs to a figure is written beside it as CSV.
 *
 * The look follows a few fixed rules: one colour per kind of mark (blue for what was measured
 * along the range, orange for the estimate), thin lines, markers with a ring in the background
 * colour, solid hairline grid, and text in the text colours only. The colours pass a check for
 * colour-blind readers, and the file carries its own dark variant.
 */
internal class Figure(
    val title: String,
    val subtitle: String,
    val x: Axis,
    val y: Axis,
    val panels: List<Panel>,
    val legend: List<Key> = emptyList(),
    val panelHeight: Int = 280,
) {
    private val width = 760
    private val left = 58
    private val right = 28
    private val plotWidth = width - left - right
    private val top = if (legend.isEmpty()) 62 else 84
    private val headingHeight = 22
    private val gap = 14
    private val bottom = 46

    private fun panelTop(i: Int) = top + i * (headingHeight + panelHeight + gap) + headingHeight

    private val height = panelTop(panels.size - 1) + panelHeight + bottom

    private fun px(v: Double) = left + (v - x.min) / (x.max - x.min) * plotWidth

    private fun py(v: Double, i: Int): Double {
        val clamped = minOf(y.max, maxOf(y.min, v))
        return panelTop(i) + (y.max - clamped) / (y.max - y.min) * panelHeight
    }

    fun toSvg(): String {
        val s = StringBuilder()
        s.append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 $width $height\" width=\"$width\" height=\"$height\" ")
        s.append("role=\"img\" aria-label=\"${esc(title)}\">\n")
        s.append(STYLE)
        s.append("<rect class=\"surface\" width=\"$width\" height=\"$height\"/>\n")
        s.append("<text class=\"title\" x=\"$left\" y=\"26\">${esc(title)}</text>\n")
        s.append("<text class=\"note\" x=\"$left\" y=\"45\">${esc(subtitle)}</text>\n")
        legend(s)
        for (i in panels.indices) panel(s, i)
        val base = panelTop(panels.size - 1) + panelHeight
        for (t in x.ticks) {
            s.append("<text class=\"tick\" text-anchor=\"middle\" x=\"${n(px(t))}\" y=\"${base + 17}\">${num(t, x.digits)}</text>\n")
        }
        s.append("<text class=\"note\" text-anchor=\"middle\" x=\"${n(left + plotWidth / 2.0)}\" y=\"${base + 37}\">${esc(x.label)}</text>\n")
        s.append("</svg>\n")
        return s.toString()
    }

    private fun legend(s: StringBuilder) {
        var at = left.toDouble()
        val yMid = 64.0
        for (key in legend) {
            when (key.kind) {
                KeyKind.CURVE -> s.append("<line class=\"curve\" x1=\"${n(at)}\" y1=\"$yMid\" x2=\"${n(at + 18)}\" y2=\"$yMid\"/>\n")
                KeyKind.DOT -> s.append("<circle class=\"dot\" cx=\"${n(at + 9)}\" cy=\"$yMid\" r=\"5\"/>\n")
                KeyKind.RULE -> s.append("<line class=\"rule\" x1=\"${n(at + 9)}\" y1=\"${yMid - 8}\" x2=\"${n(at + 9)}\" y2=\"${yMid + 8}\"/>\n")
            }
            s.append("<text class=\"note\" x=\"${n(at + 25)}\" y=\"${yMid + 4}\">${esc(key.label)}</text>\n")
            // The system font is close to 6.3 px a character at this size; the keys only need not to collide.
            at += 25 + key.label.length * 6.0 + 18
        }
    }

    private fun panel(s: StringBuilder, i: Int) {
        val p = panels[i]
        val t = panelTop(i)
        s.append("<text class=\"heading\" x=\"$left\" y=\"${t - 8}\">${esc(p.heading)}</text>\n")
        for (tick in y.ticks) {
            val yy = n(py(tick, i))
            s.append("<line class=\"grid\" x1=\"$left\" y1=\"$yy\" x2=\"${left + plotWidth}\" y2=\"$yy\"/>\n")
            s.append("<text class=\"tick\" text-anchor=\"end\" x=\"${left - 8}\" y=\"${n(py(tick, i) + 4)}\">${num(tick, y.digits)}</text>\n")
        }
        for (tick in x.ticks) {
            val xx = n(px(tick))
            s.append("<line class=\"grid\" x1=\"$xx\" y1=\"$t\" x2=\"$xx\" y2=\"${t + panelHeight}\"/>\n")
        }
        s.append("<line class=\"axis\" x1=\"$left\" y1=\"${t + panelHeight}\" x2=\"${left + plotWidth}\" y2=\"${t + panelHeight}\"/>\n")
        if (i == 0) {
            s.append("<text class=\"tick\" text-anchor=\"end\" x=\"${left + plotWidth}\" y=\"${t - 8}\">${esc(y.label)}</text>\n")
        }
        for (rule in p.rules) {
            if (rule.at < (if (rule.vertical) x.min else y.min) || rule.at > (if (rule.vertical) x.max else y.max)) continue
            s.append("<g><title>${esc(rule.hover)}</title>")
            if (rule.vertical) {
                val xx = n(px(rule.at))
                s.append("<line class=\"rule\" x1=\"$xx\" y1=\"$t\" x2=\"$xx\" y2=\"${t + panelHeight}\"/>")
                s.append("<line class=\"hit\" x1=\"$xx\" y1=\"$t\" x2=\"$xx\" y2=\"${t + panelHeight}\"/>")
            } else {
                val yy = n(py(rule.at, i))
                s.append("<line class=\"rule\" x1=\"$left\" y1=\"$yy\" x2=\"${left + plotWidth}\" y2=\"$yy\"/>")
                s.append("<line class=\"hit\" x1=\"$left\" y1=\"$yy\" x2=\"${left + plotWidth}\" y2=\"$yy\"/>")
                rule.label?.let {
                    s.append("<text class=\"tick\" text-anchor=\"end\" x=\"${left + plotWidth - 4}\" y=\"${n(py(rule.at, i) - 5)}\">${esc(it)}</text>")
                }
            }
            s.append("</g>\n")
        }
        for (curve in p.curves) {
            val d = StringBuilder()
            var open = false
            for (k in curve.x.indices) {
                if (curve.x[k] < x.min || curve.x[k] > x.max || curve.y[k].isNaN()) continue
                d.append(if (open) " L" else "M").append(n(px(curve.x[k]))).append(' ').append(n(py(curve.y[k], i)))
                open = true
            }
            if (open) s.append("<path class=\"curve\" d=\"$d\"/>\n")
        }
        for (dot in p.dots) {
            if (dot.x < x.min || dot.x > x.max) continue
            val cx = n(px(dot.x))
            val cy = n(py(dot.y, i))
            s.append("<g><title>${esc(dot.hover)}</title>")
            s.append("<circle class=\"dot\" cx=\"$cx\" cy=\"$cy\" r=\"5\"/>")
            s.append("<circle class=\"hit\" cx=\"$cx\" cy=\"$cy\" r=\"12\"/></g>\n")
        }
    }

    companion object {
        // Light and dark values of one palette; the dark ones are chosen for the dark background, not inverted.
        private val STYLE = """
            <style>
              svg { --surface: #ffffff; --ink: #191919; --ink-2: #666666; --grid: #e7e7e7; --axis: #c2c2c2;
                    --curve: #257de0; --dot: #f47230; font-family: system-ui, -apple-system, "Segoe UI", sans-serif; }
              @media (prefers-color-scheme: dark) {
                svg { --surface: #191919; --ink: #efefef; --ink-2: #9c9c9c; --grid: #303030; --axis: #474747;
                      --curve: #338ced; --dot: #e76624; }
              }
              .surface { fill: var(--surface); }
              .title { fill: var(--ink); font-size: 15px; font-weight: 600; }
              .heading { fill: var(--ink); font-size: 12px; }
              .note { fill: var(--ink-2); font-size: 12px; }
              .tick { fill: var(--ink-2); font-size: 11px; font-variant-numeric: tabular-nums; }
              .grid { stroke: var(--grid); stroke-width: 1; }
              .axis { stroke: var(--axis); stroke-width: 1; }
              .rule { stroke: var(--ink-2); stroke-width: 1; }
              .curve { stroke: var(--curve); stroke-width: 2; fill: none; stroke-linejoin: round; stroke-linecap: round; }
              .dot { fill: var(--dot); stroke: var(--surface); stroke-width: 2; }
              .hit { fill: transparent; stroke: transparent; stroke-width: 12; }
            </style>

        """.trimIndent()

        private fun n(v: Double): String = String.format(Locale.ROOT, "%.1f", v)

        fun num(v: Double, digits: Int): String {
            val text = String.format(Locale.ROOT, "%.${digits}f", v)
            // A minus sign of the same width as the plus sign, so signed columns line up.
            return if (text.startsWith("-")) "−" + text.substring(1) else text
        }

        fun esc(text: String): String =
            text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

        /** Decimals that the labels of [ticks] need: none for whole steps, one for tenths, else two. */
        fun digits(ticks: List<Double>): Int {
            val step = if (ticks.size > 1) ticks[1] - ticks[0] else 1.0
            fun whole(v: Double) = Math.abs(v - Math.rint(v)) < 1e-9
            return if (whole(step)) 0 else if (whole(step * 10)) 1 else 2
        }

        /** Round tick values that cover [min]..[max] with about [about] steps. */
        fun ticks(min: Double, max: Double, about: Int = 5): List<Double> {
            val raw = (max - min) / about
            val magnitude = Math.pow(10.0, Math.floor(Math.log10(raw)))
            val step = listOf(1.0, 2.0, 2.5, 5.0, 10.0).map { it * magnitude }.first { it >= raw * 0.999 }
            val out = ArrayList<Double>()
            var k = Math.ceil(min / step - 1e-9).toLong()
            while (k * step <= max + step * 1e-9) {
                out.add(k * step)
                k++
            }
            return out
        }
    }
}
