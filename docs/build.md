# 从源码构建 0.4.11

使用 Java 21 和 Mojang 官方命名。源码仓库不分发 Minecraft、其他模组、个人蓝图或游戏日志。

## 开发环境

下面的 Python 脚本按 Windows 编写。安装 Python 3.11 或更高版本，设置环境变量 `JAVA_HOME` 指向 JDK 21 根目录。在项目根目录运行。只想看调度算法时，可以先跑不需要游戏依赖的模拟。

```powershell
python -B scripts/test_material.py
```

## 编译依赖

将以下对应 NeoForge 1.21.1 的安装版 JAR 放入本地 `libs/`。游戏内可选的存储联动在源码中有编译期引用。

| 依赖 | 此版编译使用的版本 |
| --- | --- |
| Forgematica | 0.4.2+mc1.21.1 |
| Mafglib | 0.4.3+mc1.21.1 |
| Sophisticated Backpacks | 3.25.69.1979 |
| Sophisticated Core | 1.4.70.2131 |
| Tom’s Simple Storage | 2.3.2 |

也可以运行 `python scripts/collect_deps.py --mods-dir "你的游戏实例/mods"` 收集前四项并解出 Mafglib 内嵌依赖。请另行把 Tom’s Simple Storage 放到 `libs/`。不要把整个整合包放入编译路径。

### Gradle 开发构建

使用本机 Gradle 和 JDK 21 运行 `gradle build`。项目使用 ModDevGradle 2.0.141，首次运行需要联网解析 NeoForge 21.1.233 和映射。此途径未在本次发布环境完成联网验证。

### 已验证的离线构建

如有现成的 NeoForge 21.1.233 开发环境，把编译类路径的 JAR 放在 `cpjars/` 顶层，包括已合并并打补丁的 Minecraft 1.21.1 官方命名开发包、NeoForge universal 和依赖库。普通游戏客户端 JAR 不能直接代替开发包。

```powershell
python scripts/build_mod.py
python scripts/check_compat.py
python -B scripts/test_terminal.py
```

输出在 `build/libs/`。仅将生成的 Soul_Return JAR 放入游戏实例。发行说明中的 SHA-256 对应实测二进制，重新构建时 ZIP 条目的时间戳可能导致整个 JAR 的哈希变化。

## 回放与诊断

- 提供自己的蓝图运行 `python -B scripts/test_material.py "示例.litematic"`，需要上述编译依赖。模拟能检查物料顺序、背包压力和收支，无法模拟真实服务器的网络延迟。
- 运行 `python -B scripts/print_stats.py "logs/latest.log"` 汇总任务。分享诊断前请删去玩家名、服务器地址、聊天和本机路径。
- 等手时间长时看 `HAND_SYNC`，背包压力看 `SPACE`，外部收货看 `RECEIPT_PARTIAL` 和 `RECEIPT_UNCONFIRMED`。收尾看 `CLEANUP` 和 `MATERIAL_BALANCE`。来源库存有差额时，先排除自动化、其他玩家操作和迟到回包，再核对实际库存。
