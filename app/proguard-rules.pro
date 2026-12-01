# 无反射、无第三方库，默认 R8 规则即可。
# 清单中声明的组件由 R8 自动保留。

# 保留辅助功能服务（由系统按类名实例化，属清单引用，R8 已保留；此处显式声明更稳妥）
-keep class com.deepseek.shade.ShieldAccessibilityService { *; }
