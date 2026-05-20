# Debug Variable Snapshot

一个简单实用的 JetBrains IDE 插件：在调试暂停时，把当前 stack frame 的变量树保存到本地 JSON 文件。

## 功能

- `Tools > Save Debug Variables`：手动保存当前暂停点变量。
- `Tools > Auto Save Debug Variables`：开关自动保存，默认只在命中断点暂停时记录。
- `Settings > Tools > Debug Variable Snapshot`：
  - 设置输出目录。
  - 设置自动记录模式：仅断点暂停 / 所有暂停。
  - 设置单次最多保存变量节点数。
  - 设置单个值最大长度。
  - 设置递归展开深度。
  - 启用并编辑黑名单变量通配符列表。
  - 启用并编辑白名单变量通配符列表。
  - 开关保存成功通知。
- 默认输出到当前项目下的 `.debug-variable-snapshots/variables_yyyy-MM-dd_HH-mm-ss.json`。

## JSON 示例

每次 debugger 从启动到关闭会生成一个完整 JSON 文件：

```json
{
  "schemaVersion": "2",
  "sessionStartedAt": "2026-05-20T10:15:22.120+08:00",
  "sessionStoppedAt": "2026-05-20T10:20:22.120+08:00",
  "projectName": "demo",
  "sessionName": "Debug App",
  "runProfileName": "App",
  "snapshots": [
    {
      "schemaVersion": "1",
      "capturedAt": "2026-05-20T10:16:00.120+08:00",
      "captureMode": "auto",
      "location": {
        "filePath": "main.go",
        "line": 42,
        "offset": 1380
      },
      "variables": [
        {
          "name": "user",
          "type": "main.User",
          "value": "{...}",
          "hasChildren": true,
          "children": [
            {
              "name": "Name",
              "type": "string",
              "value": "\"Ada\"",
              "hasChildren": false,
              "childrenTruncated": false,
              "truncated": false
            }
          ],
          "childrenTruncated": false,
          "truncated": false
        }
      ],
      "warnings": []
    }
  ]
}
```

## 运行

需要 JDK 21 或者在 IntelliJ IDEA 里用 bundled JetBrains Runtime 作为 Gradle JVM。

```powershell
.\gradlew.bat runIde
```

如果本机没有 Java/Gradle 命令，也可以直接用 IntelliJ IDEA 打开本目录，等待 Gradle 导入后运行 `runIde` 任务。

## 递归与排除

插件会通过 JetBrains XDebugger 的通用 children API 递归展开变量。对于 Go 的 `map`、`*map`、struct、slice、指针等，只要 GoLand 调试器变量面板可以展开，JSON 里也会保存对应的子节点。

默认黑名单启用，白名单关闭。默认黑名单偏保守，只排除常见编译器/调试器生成名称：

```text
__*
$*
this$*
val$*
_
.autotmp_*
.dict*
~r*
runtime.*
go.itab.*
```

排除列表支持每行一个通配符，也支持用逗号或分号分隔。匹配会同时作用于变量名和完整路径。

白名单启用后，只保存白名单匹配的变量。白名单也支持每行一个通配符，匹配变量名或完整路径。示例：

```text
user
request.Headers
order.*
```

## 自动记录

默认启用自动记录，模式为 `Breakpoint pauses only`。这种模式只在当前暂停位置匹配启用的行断点时记录变量。比如断点在第 23 行和第 77 行，命中第 23 行会记录，随后 step 到第 24、25 行不会记录。

如果切换为 `All pauses`，每次 debugger 暂停都会记录，包括 step over、step into、手动 pause 等。

## 当前边界

递归读取依赖 IDE 调试器暴露出来的变量树，不直接绕过调试器读取内存。为了避免大对象、超大 map 或循环引用造成卡顿，建议保留合理的 `Max recursive depth` 和 `Max variables per snapshot`。
