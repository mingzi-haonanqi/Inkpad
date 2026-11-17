# 砚 Inkpad · CanvasCore 算法层 Python 参考实现
#
# 用途：作为 iOS (Swift) 与 Android (Kotlin) 两端算法实现的「规格基准」。
# 两端源码共享同一套参数与测试向量，本参考实现负责把算法的正确性
# 在无平台依赖的环境下跑通验证。
#
# 约束（与《前端设计文档》第六章一致）：
#   - 纯计算，无 IO、无 UI、无数据库依赖
#   - 坐标 0–32767 定点整数，原点页面左上
#   - 参数：One Euro Filter minCutoff=1.0, beta=0.007, dCutoff=1.0
#           RDP 容差 ε=0.6，笔宽 width = base*(0.3+0.7*pressure^γ)，γ=0.7
