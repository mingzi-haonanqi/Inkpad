import Foundation

// 砚 Inkpad · 数学函数图（R19，M3-3）：表达式 AST 解析 → 求值 → 采样绘图。
//
// 纯计算层：词法/语法分析、AST 求值、采样、两段式识别封装。
// 支持多项式、三角函数、指数/对数、幂、根式(sqrt)、绝对值(|x|/abs)、常量 pi/e。

public enum GraphCore {
    public static let defaultSamples = 256
    public static let defaultXMin = -10.0
    public static let defaultXMax = 10.0
    public static let detectConfidenceThreshold = 0.55
    public static let generateConfidenceThreshold = 0.55

    public indirect enum Node {
        case num(Double)
        case const(Double)
        case variable
        case unary(op: String, child: Node)
        case binary(op: String, left: Node, right: Node)
        case function(name: String, args: [Node])
    }

    public struct ParseResult {
        public var ok: Bool
        public var root: Node?
        public var error: String
    }

    public struct GraphSample {
        public var xs: [Double]
        public var ys: [Double]
    }

    public struct GraphCandidate {
        public var isFunction: Bool
        public var confidence: Double
    }

    public struct GeneratedGraph {
        public var ok: Bool
        public var expression: String
        public var xs: [Double]
        public var ys: [Double]
        public var error: String
    }

    private static let constants: [String: Double] = ["pi": Double.pi, "e": M_E]

    // MARK: - 词法

    private enum Tok {
        case num(String)
        case ident(String)
        case op(String)
        case lparen
        case rparen
        case comma
        case pipe
    }

    private static func tokenize(_ s: String) -> [Tok] {
        var out: [Tok] = []
        let chars = Array(s)
        var i = 0
        while i < chars.count {
            let c = chars[i]
            if c.isWhitespace { i += 1; continue }
            if c.isNumber || c == "." {
                var j = i
                while j < chars.count && (chars[j].isNumber || chars[j] == ".") { j += 1 }
                out.append(.num(String(chars[i..<j])))
                i = j
                continue
            }
            if c.isLetter {
                var j = i
                while j < chars.count && (chars[j].isLetter || chars[j].isNumber || chars[j] == "_") { j += 1 }
                out.append(.ident(String(chars[i..<j])))
                i = j
                continue
            }
            if "+-*/^".contains(c) { out.append(.op(String(c))); i += 1; continue }
            if c == "(" { out.append(.lparen); i += 1; continue }
            if c == ")" { out.append(.rparen); i += 1; continue }
            if c == "," { out.append(.comma); i += 1; continue }
            if c == "|" { out.append(.pipe); i += 1; continue }
            // 无法识别的字符，抛错
            throw NSError(domain: "GraphCore", code: 1, userInfo: [NSLocalizedDescriptionKey: "无法识别的字符: \(c)"])
        }
        return out
    }

    // MARK: - 语法

    private final class Parser {
        let tokens: [Tok]
        var pos = 0

        init(_ tokens: [Tok]) { self.tokens = tokens }

        func peek() -> Tok? { pos < tokens.count ? tokens[pos] : nil }
        func advance() -> Tok? {
            let t = peek()
            if t != nil { pos += 1 }
            return t
        }

        func parse() -> ParseResult {
            do {
                let root = try parseExpression()
                if pos != tokens.count {
                    return ParseResult(ok: false, root: nil, error: "多余 token")
                }
                return ParseResult(ok: true, root: root, error: "")
            } catch {
                return ParseResult(ok: false, root: nil, error: (error as NSError).localizedDescription)
            }
        }

        private func isOp(_ t: Tok?, _ set: String) -> Bool {
            if case .op(let v)? = t { return set.contains(v) }
            return false
        }

        func parseExpression() throws -> Node {
            var node = try parseTerm()
            while isOp(peek(), "+-") {
                let op = advance()!
                if case .op(let v) = op {
                    node = .binary(op: v, left: node, right: try parseTerm())
                }
            }
            return node
        }

        func parseTerm() throws -> Node {
            var node = try parseUnary()
            while isOp(peek(), "*/") {
                let op = advance()!
                if case .op(let v) = op {
                    node = .binary(op: v, left: node, right: try parseUnary())
                }
            }
            return node
        }

        func parseUnary() throws -> Node {
            if isOp(peek(), "+-") {
                let op = advance()!
                let operand = try parseUnary()
                if case .op(let v) = op, v == "-" {
                    return .unary(op: "-", child: operand)
                }
                return operand
            }
            return try parsePower()
        }

        func parsePower() throws -> Node {
            let node = try parsePrimary()
            if isOp(peek(), "^") {
                _ = advance()
                return .binary(op: "^", left: node, right: try parseUnary())
            }
            return node
        }

        func parsePrimary() throws -> Node {
            guard let t = advance() else { throw NSError(domain: "GraphCore", code: 2, userInfo: [NSLocalizedDescriptionKey: "表达式不完整"]) }
            switch t {
            case .num(let v):
                return .num(Double(v) ?? 0.0)
            case .ident(let name):
                if case .lparen? = peek() {
                    _ = advance()
                    var args: [Node] = []
                    if case .rparen? = peek() {
                        // 无参数
                    } else {
                        args.append(try parseExpression())
                        while case .comma? = peek() {
                            _ = advance()
                            args.append(try parseExpression())
                        }
                    }
                    guard case .rparen? = peek() else { throw NSError(domain: "GraphCore", code: 3, userInfo: [NSLocalizedDescriptionKey: "函数缺少右括号"]) }
                    _ = advance()
                    return .function(name: name, args: args)
                }
                if let c = constants[name] { return .const(c) }
                return .variable
            case .lparen:
                let node = try parseExpression()
                guard case .rparen? = peek() else { throw NSError(domain: "GraphCore", code: 4, userInfo: [NSLocalizedDescriptionKey: "缺少右括号"]) }
                _ = advance()
                return node
            case .pipe:
                let node = try parseExpression()
                guard case .pipe? = peek() else { throw NSError(domain: "GraphCore", code: 5, userInfo: [NSLocalizedDescriptionKey: "绝对值缺少右 |"]) }
                _ = advance()
                return .function(name: "abs", args: [node])
            default:
                throw NSError(domain: "GraphCore", code: 6, userInfo: [NSLocalizedDescriptionKey: "意外的 token"])
            }
        }
    }

    public static func parseExpression(_ s: String) -> ParseResult {
        let tokens: [Tok]
        do { tokens = try tokenize(s) } catch {
            return ParseResult(ok: false, root: nil, error: (error as NSError).localizedDescription)
        }
        if tokens.isEmpty { return ParseResult(ok: false, root: nil, error: "空表达式") }
        return Parser(tokens).parse()
    }

    // MARK: - 求值

    private static func applyFunc(_ name: String, _ args: [Double]) -> Double {
        switch name {
        case "sin": return sin(args[0])
        case "cos": return cos(args[0])
        case "tan": return tan(args[0])
        case "asin": return asin(args[0])
        case "acos": return acos(args[0])
        case "atan": return atan(args[0])
        case "sqrt": return args[0].squareRoot()
        case "abs": return abs(args[0])
        case "exp": return exp(args[0])
        case "ln": return log(args[0])
        case "log": return log10(args[0])
        default: throw NSError(domain: "GraphCore", code: 7, userInfo: [NSLocalizedDescriptionKey: "未知函数: \(name)"])
        }
    }

    public static func evaluate(_ root: Node, x: Double) -> Double {
        switch root {
        case .num(let v): return v
        case .const(let v): return v
        case .variable: return x
        case .unary(let op, let child):
            let v = evaluate(child, x: x)
            return op == "-" ? -v : v
        case .binary(let op, let l, let r):
            let lv = evaluate(l, x: x)
            let rv = evaluate(r, x: x)
            switch op {
            case "+": return lv + rv
            case "-": return lv - rv
            case "*": return lv * rv
            case "/": return lv / rv
            case "^": return pow(lv, rv)
            default: return 0.0
            }
        case .function(let name, let args):
            return applyFunc(name, args.map { evaluate($0, x: x) })
        }
    }

    // MARK: - 采样

    public static func sampleFunction(
        _ root: Node,
        xMin: Double = defaultXMin,
        xMax: Double = defaultXMax,
        samples: Int = defaultSamples
    ) -> GraphSample {
        var xs: [Double] = []
        var ys: [Double] = []
        guard samples > 1 else { return GraphSample(xs: xs, ys: ys) }
        let step = (xMax - xMin) / Double(samples - 1)
        for i in 0..<samples {
            let x = xMin + Double(i) * step
            let y: Double
            do { y = try evaluateThrowing(root, x: x) } catch { continue }
            if y.isFinite { xs.append(x); ys.append(y) }
        }
        return GraphSample(xs: xs, ys: ys)
    }

    private static func evaluateThrowing(_ root: Node, x: Double) throws -> Double {
        // 与 evaluate 相同，但抛错供采样跳过非有限值
        try _evaluate(root, x: x)
    }

    private static func _evaluate(_ root: Node, x: Double) throws -> Double {
        switch root {
        case .num(let v): return v
        case .const(let v): return v
        case .variable: return x
        case .unary(let op, let child):
            let v = try _evaluate(child, x: x)
            return op == "-" ? -v : v
        case .binary(let op, let l, let r):
            let lv = try _evaluate(l, x: x)
            let rv = try _evaluate(r, x: x)
            switch op {
            case "+": return lv + rv
            case "-": return lv - rv
            case "*": return lv * rv
            case "/":
                guard rv != 0 else { throw NSError(domain: "GraphCore", code: 8, userInfo: [NSLocalizedDescriptionKey: "除以零"]) }
                return lv / rv
            case "^": return pow(lv, rv)
            default: throw NSError(domain: "GraphCore", code: 9, userInfo: [NSLocalizedDescriptionKey: "未知二元运算"])
            }
        case .function(let name, let args):
            let vals = try args.map { try _evaluate($0, x: x) }
            return try _applyFunc(name, vals)
        }
    }

    private static func _applyFunc(_ name: String, _ args: [Double]) throws -> Double {
        switch name {
        case "sin": return sin(args[0])
        case "cos": return cos(args[0])
        case "tan": return tan(args[0])
        case "asin": return asin(args[0])
        case "acos": return acos(args[0])
        case "atan": return atan(args[0])
        case "sqrt":
            guard args[0] >= 0 else { throw NSError(domain: "GraphCore", code: 10, userInfo: [NSLocalizedDescriptionKey: "sqrt 负数"]) }
            return args[0].squareRoot()
        case "abs": return abs(args[0])
        case "exp": return exp(args[0])
        case "ln":
            guard args[0] > 0 else { throw NSError(domain: "GraphCore", code: 11, userInfo: [NSLocalizedDescriptionKey: "ln 非正"]) }
            return log(args[0])
        case "log":
            guard args[0] > 0 else { throw NSError(domain: "GraphCore", code: 12, userInfo: [NSLocalizedDescriptionKey: "log 非正"]) }
            return log10(args[0])
        default: throw NSError(domain: "GraphCore", code: 13, userInfo: [NSLocalizedDescriptionKey: "未知函数: \(name)"])
        }
    }

    // MARK: - 两段式

    public static func detectOnly(_ confidence: Double) -> GraphCandidate {
        GraphCandidate(isFunction: confidence >= detectConfidenceThreshold, confidence: confidence)
    }

    public static func detectAndGenerate(_ expression: String, confidence: Double) -> GeneratedGraph {
        if confidence < generateConfidenceThreshold {
            return GeneratedGraph(ok: false, expression: "", xs: [], ys: [], error: "")
        }
        let r = parseExpression(expression)
        if !r.ok {
            return GeneratedGraph(ok: false, expression: "", xs: [], ys: [], error: r.error)
        }
        let g = sampleFunction(r.root!)
        if g.xs.isEmpty {
            return GeneratedGraph(ok: false, expression: "", xs: [], ys: [], error: "无可绘图点")
        }
        return GeneratedGraph(ok: true, expression: expression, xs: g.xs, ys: g.ys, error: "")
    }
}
