package com.inkpad.canvas

import kotlin.math.abs
import kotlin.math.log
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * 数学函数图（R19，M3-3）：表达式 AST 解析 → 求值 → 采样绘图。
 *
 * 纯计算层：词法/语法分析、AST 求值、采样、两段式识别封装。
 * 支持多项式、三角函数、指数/对数、幂、根式(sqrt)、绝对值(|x|/abs)、常量 pi/e。
 */
object Graph {
    const val DEFAULT_SAMPLES = 256
    const val DEFAULT_X_MIN = -10.0
    const val DEFAULT_X_MAX = 10.0

    /** 候选判定阈值（detectOnly）。 */
    const val DETECT_CONFIDENCE_THRESHOLD = 0.55

    /** 精确解析阈值（detectAndGenerate）。 */
    const val GENERATE_CONFIDENCE_THRESHOLD = 0.55

    sealed class Node {
        class Num(val value: Double) : Node()
        class Const(val value: Double) : Node()
        class Var : Node()
        class Unary(val op: String, val child: Node) : Node()
        class Binary(val op: String, val left: Node, val right: Node) : Node()
        class Func(val name: String, val args: List<Node>) : Node()
    }

    data class ParseResult(val ok: Boolean, val root: Node? = null, val error: String = "")

    data class GraphSample(val xs: List<Double>, val ys: List<Double>)

    data class GraphCandidate(val isFunction: Boolean, val confidence: Double = 0.0)

    data class GeneratedGraph(
        val ok: Boolean,
        val expression: String = "",
        val xs: List<Double> = emptyList(),
        val ys: List<Double> = emptyList(),
        val error: String = "",
    )

    // ---- 词法 ----
    private sealed class Tok {
        class Num(val v: String) : Tok()
        class Ident(val v: String) : Tok()
        class Op(val v: String) : Tok()
        object LParen : Tok()
        object RParen : Tok()
        object Comma : Tok()
        object Pipe : Tok()
    }

    private fun tokenize(s: String): List<Tok> {
        val out = mutableListOf<Tok>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c.isWhitespace() -> i++
                c.isDigit() || c == '.' -> {
                    var j = i
                    while (j < s.length && (s[j].isDigit() || s[j] == '.')) j++
                    out.add(Tok.Num(s.substring(i, j)))
                    i = j
                }
                c.isLetter() -> {
                    var j = i
                    while (j < s.length && (s[j].isLetterOrDigit() || s[j] == '_')) j++
                    out.add(Tok.Ident(s.substring(i, j)))
                    i = j
                }
                c in "+-*/^" -> { out.add(Tok.Op(c.toString())); i++ }
                c == '(' -> { out.add(Tok.LParen); i++ }
                c == ')' -> { out.add(Tok.RParen); i++ }
                c == ',' -> { out.add(Tok.Comma); i++ }
                c == '|' -> { out.add(Tok.Pipe); i++ }
                else -> throw IllegalArgumentException("无法识别的字符: $c")
            }
        }
        return out
    }

    // ---- 语法（递归下降）----
    private class Parser(private val tokens: List<Tok>) {
        private var pos = 0

        private fun peek(): Tok? = if (pos < tokens.size) tokens[pos] else null
        private fun advance(): Tok? {
            val t = peek()
            if (t != null) pos++
            return t
        }

        fun parse(): ParseResult = try {
            val root = parseExpression()
            if (pos != tokens.size) ParseResult(false, error = "多余 token: ${tokens[pos]}")
            else ParseResult(true, root = root)
        } catch (e: Exception) {
            ParseResult(false, error = e.message ?: "解析失败")
        }

        private fun parseExpression(): Node {
            var node = parseTerm()
            while (true) {
                val t = peek()
                if (t is Tok.Op && t.v in "+-") {
                    advance()
                    node = Node.Binary(t.v, node, parseTerm())
                } else return node
            }
        }

        private fun parseTerm(): Node {
            var node = parseUnary()
            while (true) {
                val t = peek()
                if (t is Tok.Op && t.v in "*/") {
                    advance()
                    node = Node.Binary(t.v, node, parseUnary())
                } else return node
            }
        }

        private fun parseUnary(): Node {
            val t = peek()
            if (t is Tok.Op && t.v in "+-") {
                advance()
                val operand = parseUnary()
                return if (t.v == "-") Node.Unary("-", operand) else operand
            }
            return parsePower()
        }

        private fun parsePower(): Node {
            val node = parsePrimary()
            val t = peek()
            if (t is Tok.Op && t.v == "^") {
                advance()
                return Node.Binary("^", node, parseUnary())
            }
            return node
        }

        private fun parsePrimary(): Node {
            val t = advance() ?: throw IllegalArgumentException("表达式不完整")
            return when (t) {
                is Tok.Num -> Node.Num(t.v.toDouble())
                is Tok.Ident -> {
                    if (peek() is Tok.LParen) {
                        advance()
                        val args = mutableListOf<Node>()
                        if (peek() !is Tok.RParen) {
                            args.add(parseExpression())
                            while (peek() is Tok.Comma) {
                                advance()
                                args.add(parseExpression())
                            }
                        }
                        if (peek() !is Tok.RParen) throw IllegalArgumentException("函数缺少右括号")
                        advance()
                        Node.Func(t.v, args)
                    } else if (t.v in CONSTANTS) {
                        Node.Const(CONSTANTS[t.v]!!)
                    } else {
                        Node.Var()
                    }
                }
                is Tok.LParen -> {
                    val node = parseExpression()
                    if (peek() !is Tok.RParen) throw IllegalArgumentException("缺少右括号")
                    advance()
                    node
                }
                is Tok.Pipe -> {
                    val node = parseExpression()
                    if (peek() !is Tok.Pipe) throw IllegalArgumentException("绝对值缺少右 |")
                    advance()
                    Node.Func("abs", listOf(node))
                }
                else -> throw IllegalArgumentException("意外的 token: $t")
            }
        }
    }

    private val CONSTANTS: Map<String, Double> = mapOf("pi" to Math.PI, "e" to Math.E)

    fun parseExpression(s: String): ParseResult {
        val tokens = try { tokenize(s) } catch (e: Exception) {
            return ParseResult(false, error = e.message ?: "词法错误")
        }
        if (tokens.isEmpty()) return ParseResult(false, error = "空表达式")
        return Parser(tokens).parse()
    }

    // ---- 求值 ----
    private fun applyFunc(name: String, args: List<Double>): Double = when (name) {
        "sin" -> kotlin.math.sin(args[0])
        "cos" -> kotlin.math.cos(args[0])
        "tan" -> kotlin.math.tan(args[0])
        "asin" -> kotlin.math.asin(args[0])
        "acos" -> kotlin.math.acos(args[0])
        "atan" -> kotlin.math.atan(args[0])
        "sqrt" -> sqrt(args[0])
        "abs" -> abs(args[0])
        "exp" -> kotlin.math.exp(args[0])
        "ln" -> ln(args[0])
        "log" -> log(args[0], 10.0)
        else -> throw IllegalArgumentException("未知函数: $name")
    }

    fun evaluate(root: Node, x: Double): Double = when (root) {
        is Node.Num -> root.value
        is Node.Const -> root.value
        is Node.Var -> x
        is Node.Unary -> {
            val v = evaluate(root.child, x)
            if (root.op == "-") -v else v
        }
        is Node.Binary -> {
            val l = evaluate(root.left, x)
            val r = evaluate(root.right, x)
            when (root.op) {
                "+" -> l + r
                "-" -> l - r
                "*" -> l * r
                "/" -> l / r
                "^" -> l.pow(r)
                else -> throw IllegalArgumentException("未知二元运算: ${root.op}")
            }
        }
        is Node.Func -> applyFunc(root.name, root.args.map { evaluate(it, x) })
    }

    // ---- 采样 ----
    fun sampleFunction(
        root: Node,
        xMin: Double = DEFAULT_X_MIN,
        xMax: Double = DEFAULT_X_MAX,
        samples: Int = DEFAULT_SAMPLES,
    ): GraphSample {
        val xs = mutableListOf<Double>()
        val ys = mutableListOf<Double>()
        if (samples <= 1) return GraphSample(xs, ys)
        val step = (xMax - xMin) / (samples - 1)
        for (i in 0 until samples) {
            val x = xMin + i * step
            val y = try { evaluate(root, x) } catch (e: Exception) { continue }
            if (y.isFinite()) { xs.add(x); ys.add(y) }
        }
        return GraphSample(xs, ys)
    }

    // ---- 两段式 ----
    fun detectOnly(confidence: Double): GraphCandidate = GraphCandidate(
        isFunction = confidence >= DETECT_CONFIDENCE_THRESHOLD,
        confidence = confidence,
    )

    fun detectAndGenerate(expression: String, confidence: Double): GeneratedGraph {
        if (confidence < GENERATE_CONFIDENCE_THRESHOLD) return GeneratedGraph(false)
        val r = parseExpression(expression)
        if (!r.ok) return GeneratedGraph(false, error = r.error)
        val g = try { sampleFunction(r.root!!) } catch (e: Exception) {
            return GeneratedGraph(false, error = "求值失败")
        }
        if (g.xs.isEmpty()) return GeneratedGraph(false, error = "无可绘图点")
        return GeneratedGraph(true, expression = expression, xs = g.xs, ys = g.ys)
    }
}
