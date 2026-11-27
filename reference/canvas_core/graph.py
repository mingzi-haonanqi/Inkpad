"""数学函数图（R19，M3-3）：手写表达式识别 → AST 解析 → 求值绘图。

对应设计 3.5「R19 数学函数检测与动态函数图」：
- 检测：手写内容识别为数学函数表达式（如 y = x²、y = sin x）
- 生成：解析后生成动态函数图，默认隐藏
- 触发：双击手写函数 → 下方展开（两段式：detectOnly → detectAndGenerate）
- 边界：低置信度/非函数不生成，静默不提示；生成物不改变手写，走撤销栈

本模块是纯计算层：
1. 表达式词法 + 语法分析（手写 AST）
2. AST 求值（多项式/三角/指对数/幂/根式/绝对值/分段）
3. 采样绘图点（x 范围 → y 序列）
4. 两段式识别的决策封装（detectOnly / detectAndGenerate）

实际手写识别由端侧模型（CoreML / TFLite）完成，本模块提供
「识别文本串 → 结构化表达式 → 求值 → 绘图」的纯计算管线。
"""
from __future__ import annotations

import math
from dataclasses import dataclass, field
from typing import Callable, Dict, List, Optional, Tuple

# 支持的函数名（设计 3.5 R19 支持范围）
_FUNCTIONS: Dict[str, Callable[[float], float]] = {
    "sin": math.sin,
    "cos": math.cos,
    "tan": math.tan,
    "asin": math.asin,
    "acos": math.acos,
    "atan": math.atan,
    "sqrt": math.sqrt,
    "abs": abs,
    "exp": math.exp,
    "ln": math.log,
    "log": math.log10,
}

_CONSTANTS: Dict[str, float] = {
    "pi": math.pi,
    "e": math.e,
}

# 采样参数
DEFAULT_SAMPLES = 256       # 每张图采样点数
DEFAULT_X_MIN = -10.0
DEFAULT_X_MAX = 10.0


@dataclass
class Node:
    """表达式 AST 节点。

    kind: num / var / unary / binary / func / const
    op: 运算符（unary/binary 用）
    val: 数值（num/const 用）
    name: 变量名/函数名（var/func 用）
    children: 子节点
    """
    kind: str
    op: str = ""
    val: float = 0.0
    name: str = ""
    children: List["Node"] = field(default_factory=list)


@dataclass
class ParseResult:
    """解析结果。"""
    ok: bool
    root: Optional[Node] = None
    error: str = ""


# ---------------------------------------------------------------------------
# 词法分析
# ---------------------------------------------------------------------------

_TOKEN_NUM = "num"
_TOKEN_IDENT = "ident"
_TOKEN_OP = "op"
_TOKEN_LPAREN = "lparen"
_TOKEN_RPAREN = "rparen"
_TOKEN_COMMA = "comma"
_TOKEN_PIPE = "pipe"


def _tokenize(s: str) -> List[Tuple[str, str]]:
    """把表达式字符串切分为 token 序列。

    支持：数字、变量名（x/y/pi/e）、函数名、+-*/^()、|、,、空格。
    """
    tokens: List[Tuple[str, str]] = []
    i = 0
    n = len(s)
    while i < n:
        c = s[i]
        if c.isspace():
            i += 1
            continue
        if c.isdigit() or c == ".":
            j = i
            while j < n and (s[j].isdigit() or s[j] == "."):
                j += 1
            tokens.append((_TOKEN_NUM, s[i:j]))
            i = j
            continue
        if c.isalpha():
            j = i
            while j < n and (s[j].isalnum() or s[j] == "_"):
                j += 1
            tokens.append((_TOKEN_IDENT, s[i:j]))
            i = j
            continue
        if c in "+-*/^":
            tokens.append((_TOKEN_OP, c))
            i += 1
            continue
        if c == "(":
            tokens.append((_TOKEN_LPAREN, c))
            i += 1
            continue
        if c == ")":
            tokens.append((_TOKEN_RPAREN, c))
            i += 1
            continue
        if c == ",":
            tokens.append((_TOKEN_COMMA, c))
            i += 1
            continue
        if c == "|":
            tokens.append((_TOKEN_PIPE, c))
            i += 1
            continue
        raise ValueError(f"无法识别的字符: {c}")
    return tokens


# ---------------------------------------------------------------------------
# 语法分析（递归下降）
# ---------------------------------------------------------------------------

class _Parser:
    def __init__(self, tokens: List[Tuple[str, str]]):
        self.tokens = tokens
        self.pos = 0

    def peek(self) -> Optional[Tuple[str, str]]:
        return self.tokens[self.pos] if self.pos < len(self.tokens) else None

    def advance(self) -> Optional[Tuple[str, str]]:
        t = self.peek()
        if t is not None:
            self.pos += 1
        return t

    def parse(self) -> ParseResult:
        try:
            root = self.parse_expression()
            if self.pos != len(self.tokens):
                return ParseResult(False, error=f"多余 token: {self.tokens[self.pos]}")
            return ParseResult(True, root=root)
        except (ValueError, ZeroDivisionError) as e:
            return ParseResult(False, error=str(e))

    def parse_expression(self) -> Node:
        """expression := term (('+'|'-') term)*"""
        node = self.parse_term()
        while True:
            t = self.peek()
            if t is not None and t[0] == _TOKEN_OP and t[1] in "+-":
                self.advance()
                right = self.parse_term()
                node = Node("binary", op=t[1], children=[node, right])
            else:
                return node

    def parse_term(self) -> Node:
        """term := unary (('*'|'/') unary)*"""
        node = self.parse_unary()
        while True:
            t = self.peek()
            if t is not None and t[0] == _TOKEN_OP and t[1] in "*/":
                self.advance()
                right = self.parse_unary()
                node = Node("binary", op=t[1], children=[node, right])
            else:
                return node

    def parse_unary(self) -> Node:
        """unary := ('-'|'+') unary | power"""
        t = self.peek()
        if t is not None and t[0] == _TOKEN_OP and t[1] in "+-":
            self.advance()
            operand = self.parse_unary()
            if t[1] == "-":
                return Node("unary", op="-", children=[operand])
            return operand
        return self.parse_power()

    def parse_power(self) -> Node:
        """power := primary ('^' unary)?  （右结合）"""
        node = self.parse_primary()
        t = self.peek()
        if t is not None and t[0] == _TOKEN_OP and t[1] == "^":
            self.advance()
            right = self.parse_unary()
            node = Node("binary", op="^", children=[node, right])
        return node

    def parse_primary(self) -> Node:
        t = self.advance()
        if t is None:
            raise ValueError("表达式不完整")
        kind, val = t
        if kind == _TOKEN_NUM:
            return Node("num", val=float(val))
        if kind == _TOKEN_IDENT:
            # 函数调用？
            if self.peek() is not None and self.peek()[0] == _TOKEN_LPAREN:
                self.advance()  # '('
                args: List[Node] = []
                if self.peek() is not None and self.peek()[0] != _TOKEN_RPAREN:
                    args.append(self.parse_expression())
                    while self.peek() is not None and self.peek()[0] == _TOKEN_COMMA:
                        self.advance()
                        args.append(self.parse_expression())
                if self.peek() is None or self.peek()[0] != _TOKEN_RPAREN:
                    raise ValueError("函数缺少右括号")
                self.advance()  # ')'
                return Node("func", name=val, children=args)
            # 常量？
            if val in _CONSTANTS:
                return Node("const", name=val, val=_CONSTANTS[val])
            # 变量
            return Node("var", name=val)
        if kind == _TOKEN_LPAREN:
            node = self.parse_expression()
            if self.peek() is None or self.peek()[0] != _TOKEN_RPAREN:
                raise ValueError("缺少右括号")
            self.advance()
            return node
        if kind == _TOKEN_PIPE:
            # |expr| 绝对值
            node = self.parse_expression()
            if self.peek() is None or self.peek()[0] != _TOKEN_PIPE:
                raise ValueError("绝对值缺少右 |")
            self.advance()
            return Node("func", name="abs", children=[node])
        raise ValueError(f"意外的 token: {t}")


def parse_expression(s: str) -> ParseResult:
    """解析数学表达式字符串为 AST。

    支持：多项式、三角函数、指数/对数、幂、根式(sqrt)、绝对值(|x|或abs)、
    常量 pi/e，变量默认 x。
    """
    try:
        tokens = _tokenize(s)
    except ValueError as e:
        return ParseResult(False, error=str(e))
    if not tokens:
        return ParseResult(False, error="空表达式")
    return _Parser(tokens).parse()


# ---------------------------------------------------------------------------
# AST 求值
# ---------------------------------------------------------------------------

def evaluate(root: Node, x: float) -> float:
    """在给定 x 下求 AST 的值。"""
    kind = root.kind
    if kind == "num":
        return root.val
    if kind == "const":
        return root.val
    if kind == "var":
        return x
    if kind == "unary":
        v = evaluate(root.children[0], x)
        return -v if root.op == "-" else v
    if kind == "binary":
        left = evaluate(root.children[0], x)
        right = evaluate(root.children[1], x)
        op = root.op
        if op == "+":
            return left + right
        if op == "-":
            return left - right
        if op == "*":
            return left * right
        if op == "/":
            return left / right
        if op == "^":
            return math.pow(left, right)
        raise ValueError(f"未知二元运算: {op}")
    if kind == "func":
        fn = _FUNCTIONS.get(root.name)
        if fn is None:
            raise ValueError(f"未知函数: {root.name}")
        args = [evaluate(a, x) for a in root.children]
        return fn(*args)
    raise ValueError(f"未知节点: {kind}")


# ---------------------------------------------------------------------------
# 分段函数
# ---------------------------------------------------------------------------

@dataclass
class PiecewiseBranch:
    """分段函数的一个分支：条件 + 表达式。

    condition: 形如 "x < 0"、"x >= 0"，为空表示 else 分支。
    """
    condition: str
    expression: str


def parse_piecewise(s: str) -> Tuple[bool, List[PiecewiseBranch], str]:
    """解析分段函数表示（形如 "{x<0: -x, x>=0: x}" 或 "x<0 ? -x : x"）。

    返回 (ok, branches, error)。
    """
    branches: List[PiecewiseBranch] = []
    # 简化的分段表示：用「;」分隔各分支，每分支形如「cond: expr」
    parts = [p.strip() for p in s.split(";") if p.strip()]
    if not parts:
        return False, [], "空分段函数"
    for p in parts:
        if ":" in p:
            cond, expr = p.split(":", 1)
            branches.append(PiecewiseBranch(cond.strip(), expr.strip()))
        else:
            # 无条件的 else 分支
            branches.append(PiecewiseBranch("", p.strip()))
    return True, branches, ""


def _eval_condition(cond: str, x: float) -> bool:
    """求值单个条件（形如 "x < 0"）。"""
    cond = cond.strip()
    if not cond:
        return True
    # 支持：x < 0 / x <= 0 / x > 0 / x >= 0 / x == 0 / x != 0
    import re
    m = re.match(r"^x\s*(<=|>=|<|>|==|!=)\s*(-?\d+\.?\d*)$", cond)
    if not m:
        raise ValueError(f"无法解析条件: {cond}")
    op = m.group(1)
    rhs = float(m.group(2))
    if op == "<":
        return x < rhs
    if op == "<=":
        return x <= rhs
    if op == ">":
        return x > rhs
    if op == ">=":
        return x >= rhs
    if op == "==":
        return x == rhs
    if op == "!=":
        return x != rhs
    return False


def evaluate_piecewise(branches: List[PiecewiseBranch], x: float) -> float:
    """按顺序求值分段函数，返回第一个满足条件分支的值。"""
    for b in branches:
        if _eval_condition(b.condition, x):
            r = parse_expression(b.expression)
            if not r.ok:
                raise ValueError(r.error)
            return evaluate(r.root, x)
    raise ValueError("分段函数无匹配分支")


# ---------------------------------------------------------------------------
# 采样绘图
# ---------------------------------------------------------------------------

@dataclass
class GraphSample:
    """一张函数图的采样结果。"""
    xs: List[float]
    ys: List[float]


def sample_function(
    root: Node,
    x_min: float = DEFAULT_X_MIN,
    x_max: float = DEFAULT_X_MAX,
    samples: int = DEFAULT_SAMPLES,
) -> GraphSample:
    """对表达式求值采样，得到绘图点序列（等间距 x → y）。

    跳过非有限值（NaN/Inf，如除以零、sqrt 负数）。
    """
    xs: List[float] = []
    ys: List[float] = []
    if samples <= 1:
        return GraphSample(xs, ys)
    step = (x_max - x_min) / (samples - 1)
    for i in range(samples):
        x = x_min + i * step
        try:
            y = evaluate(root, x)
        except (ValueError, ZeroDivisionError, OverflowError):
            continue
        if math.isfinite(y):
            xs.append(x)
            ys.append(y)
    return GraphSample(xs, ys)


# ---------------------------------------------------------------------------
# 两段式识别封装（detectOnly / detectAndGenerate）
# ---------------------------------------------------------------------------

@dataclass
class GraphCandidate:
    """候选判定结果（detectOnly）。"""
    is_function: bool
    confidence: float = 0.0


@dataclass
class GeneratedGraph:
    """生成的函数图（detectAndGenerate）。"""
    ok: bool
    expression: str = ""
    xs: List[float] = field(default_factory=list)
    ys: List[float] = field(default_factory=list)
    error: str = ""


# 判定阈值（候选二分类）：低于此值判定为「非函数」
DETECT_CONFIDENCE_THRESHOLD = 0.55
# 精确解析阈值：低于此值静默不生成
GENERATE_CONFIDENCE_THRESHOLD = 0.55


def detect_only(confidence: float) -> GraphCandidate:
    """第一段：候选判定（轻量二分类置信度 → 是否数学表达式）。"""
    return GraphCandidate(
        is_function=confidence >= DETECT_CONFIDENCE_THRESHOLD,
        confidence=confidence,
    )


def detect_and_generate(expression: str, confidence: float) -> GeneratedGraph:
    """第二段：精确解析 + 生成绘图采样。

    低置信度（< 阈值）或解析失败 → 静默不生成（ok=False）。
    """
    if confidence < GENERATE_CONFIDENCE_THRESHOLD:
        return GeneratedGraph(False)
    r = parse_expression(expression)
    if not r.ok:
        return GeneratedGraph(False, error=r.error)
    try:
        g = sample_function(r.root)
    except (ValueError, ZeroDivisionError, OverflowError):
        return GeneratedGraph(False, error="求值失败")
    if not g.xs:
        return GeneratedGraph(False, error="无可绘图点")
    return GeneratedGraph(True, expression=expression, xs=g.xs, ys=g.ys)
