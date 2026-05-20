# Debug Variable Snapshot 设计文档

本文档面向“没有任何聊天记忆”的后续 AI 或开发者，用于继续开发、排查问题、打包发布和功能迭代。阅读本文后，应当可以在不依赖历史对话的情况下理解插件当前设计、代码边界和下一步改造方式。

## 1. 项目目标

`Debug Variable Snapshot` 是一个 JetBrains IntelliJ Platform 插件。它的目标是在调试器暂停时，将当前 stack frame 中的变量保存为本地 JSON 文件，方便后续分析、复盘和对比。

当前插件采用“简单实用版本”的路线：

- 使用 JetBrains XDebugger 通用 API，不绑定 Go、Java、PHP 等单一语言。
- 每次 debugger 启动到关闭视为一个完整 session。
- 每个 debug session 创建一个独立 JSON 文件。
- 支持手动保存和自动保存。
- 自动保存默认只在命中行断点时记录。
- 支持递归展开变量字段。
- 支持黑名单和白名单过滤变量。
- 输出为可读 JSON，便于人工查看和后续程序处理。

## 2. 当前工程信息

### 2.1 基础信息

- 插件名称：`Debug Variable Snapshot`
- 插件 ID：`dev.codex.debug-variable-snapshot`
- Java 包名：`dev.codex.debugsnapshot`
- Gradle root project：`debug-variable-snapshot`
- 当前插件版本：`0.3.0`
- 当前最低 IDE build：`242`
- 当前开发目标平台：`IntelliJ IDEA 2024.2.6`
- 当前 Java toolchain：`Java 21`
- JSON 依赖：`Gson 2.11.0`

关键文件：

```text
build.gradle.kts
settings.gradle.kts
src/main/resources/META-INF/plugin.xml
src/main/java/dev/codex/debugsnapshot/
```

### 2.2 构建与运行

开发运行：

```powershell
.\gradlew.bat runIde
```

打包插件：

```powershell
.\gradlew.bat clean buildPlugin
```

构建产物：

```text
build/distributions/debug-variable-snapshot-0.3.0.zip
```

在 JetBrains IDE 中安装：

1. 打开 `Settings | Plugins`。
2. 点击齿轮图标。
3. 选择 `Install Plugin from Disk...`。
4. 选择 `build/distributions/debug-variable-snapshot-0.3.0.zip`。
5. 重启 IDE。

### 2.3 兼容性定位

当前 `build.gradle.kts` 中的核心配置：

```kotlin
intellijPlatform {
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "242"
        }
    }
}
```

这表示插件声明支持 JetBrains IDE build `242` 及以上版本。用户当前遇到过的 GoLand build 例子是 `GO-252.26830.102`，因此 `sinceBuild = "242"` 可以覆盖该版本。

注意：

- `sinceBuild` 只声明安装兼容范围，不等于已经完整验证所有 IDE。
- 当前代码只依赖 `com.intellij.modules.platform` 和 XDebugger 通用 API，从设计上有跨 JetBrains IDE 的基础。
- 真正能捕获哪些变量，取决于具体语言调试器是否通过 XDebugger 暴露变量树。

## 3. 插件能力范围

### 3.1 已实现能力

- `Tools > Save Debug Variables`
  手动保存当前暂停点变量。

- `Tools > Auto Save Debug Variables`
  切换自动保存开关。

- `Settings > Tools > Debug Variable Snapshot`
  配置输出目录、递归深度、最大变量数、值长度、黑名单、白名单、通知和自动记录模式。

- 每个 debug session 一个 JSON 文件。

- 文件名格式：

```text
variables_yyyy-MM-dd_HH-mm-ss.json
```

如果同一秒内发生重名，则使用毫秒兜底：

```text
variables_yyyy-MM-dd_HH-mm-ss-SSS.json
```

- 默认输出目录：

```text
<project>/.debug-variable-snapshots/
```

- 支持递归展开变量 children。

- 支持 Go 中 `map`、`*map`、struct、slice、pointer 等常见对象的展开，但前提是 GoLand/Delve 在变量面板中也能展开这些值。

### 3.2 未实现或不保证的能力

- 不直接读取被调试进程内存。
- 不调用 Delve、JDI、Xdebug 等语言调试器私有 API。
- 不保证所有语言的所有变量类型都能完整展开。
- 不支持基于具体命中断点对象的精确事件来源，只通过当前 source position 匹配已启用行断点。
- 不支持异常断点、方法断点、字段 watchpoint 的“仅断点记录”精确判断。
- 不做 JSON 原子写入，每次保存会重写整个 session 文件。
- 没有自动化测试覆盖，目前主要依赖 Gradle 编译和手动 IDE 验证。

## 4. 架构总览

```mermaid
flowchart TD
    A["IDE project opened"] --> B["DebugSnapshotStartupActivity"]
    B --> C["DebugSnapshotService project service"]
    C --> D["Subscribe XDebuggerManager.TOPIC"]
    D --> E["Debug process started"]
    E --> F["Create session JSON file"]
    E --> G["Attach XDebugSessionListener"]
    G --> H["Debugger paused"]
    H --> I{"Auto capture enabled?"}
    I -->|No| J["Do nothing"]
    I -->|Yes| K{"Capture mode"}
    K -->|breakpoints| L["Match current source position to enabled line breakpoint"]
    K -->|all_pauses| M["Capture directly"]
    L -->|Match| M
    L -->|No match| J
    M --> N["FrameVariableCollector"]
    N --> O["Build DebugSnapshot model"]
    O --> P["Append snapshot to DebugSessionCapture"]
    P --> Q["DebugSnapshotWriter rewrites JSON"]
    G --> R["Debugger stopped"]
    R --> S["Set sessionStoppedAt and rewrite JSON"]
```

核心思想：

1. 插件启动后注册项目级服务。
2. 服务监听 debugger session 的创建、暂停、停止。
3. 每个 session 创建一个内存中的 `DebugSessionCapture`。
4. 每次保存变量时追加一个 `DebugSnapshot`。
5. 每次追加后，将整个 session 序列化成 JSON 写入磁盘。

## 5. 代码结构

### 5.1 插件声明

文件：

```text
src/main/resources/META-INF/plugin.xml
```

职责：

- 声明插件 ID、名称、vendor、description。
- 声明依赖 `com.intellij.modules.platform`。
- 注册 project service：
  - `DebugSnapshotSettings`
  - `DebugSnapshotService`
- 注册启动活动：
  - `DebugSnapshotStartupActivity`
- 注册 settings 页面：
  - `DebugSnapshotConfigurable`
- 注册 notification group：
  - `Debug Variable Snapshot`
- 注册 action：
  - `SaveVariablesAction`
  - `ToggleAutoCaptureAction`

### 5.2 启动入口

文件：

```text
src/main/java/dev/codex/debugsnapshot/DebugSnapshotStartupActivity.java
```

职责：

- 在项目启动后调用 `DebugSnapshotService.getInstance(project)`。
- 通过 project service 初始化监听逻辑。
- 实现 `StartupActivity.DumbAware`，允许 indexing 期间也能初始化。

### 5.3 核心服务

文件：

```text
src/main/java/dev/codex/debugsnapshot/DebugSnapshotService.java
```

职责：

- 监听 XDebugger process 启动。
- 为每个 `XDebugSession` 绑定 `XDebugSessionListener`。
- 在 session 开始时创建 JSON 文件。
- 在 session 暂停时按设置决定是否自动保存。
- 响应手动保存 action。
- 组装 `DebugSnapshot`。
- 管理 session 文件状态。
- 在 session 停止时补写 `sessionStoppedAt`。

关键字段：

```java
private final Project project;
private final FrameVariableCollector collector = new FrameVariableCollector();
private final Map<XDebugSession, SessionFileState> sessionFiles = new IdentityHashMap<>();
```

`sessionFiles` 使用 `IdentityHashMap`，以 `XDebugSession` 对象身份作为 key，避免不同 session 逻辑相等导致混淆。

关键方法：

- `saveCurrentSnapshot(CaptureMode captureMode)`
  获取当前 session 和当前 frame，触发变量采集。

- `attachSessionListener(XDebugSession session)`
  给 session 挂载 pause/stop 监听。

- `shouldAutoCapture(XDebugSession session, DebugSnapshotSettings.State settings)`
  判断自动记录是否应该触发。

- `isAtEnabledLineBreakpoint(XSourcePosition position)`
  判断当前 source position 是否匹配启用中的行断点。

- `ensureSessionFile(XDebugSession session, State settings)`
  获取或创建当前 session 对应文件。

- `finishSessionFile(XDebugSession session)`
  session 停止时写入停止时间。

### 5.4 变量采集器

文件：

```text
src/main/java/dev/codex/debugsnapshot/capture/FrameVariableCollector.java
```

职责：

- 通过 XDebugger API 从 `XStackFrame` 读取变量 children。
- 递归展开 `XValue`。
- 获取变量展示值、类型、是否有 children。
- 应用黑名单和白名单。
- 控制最大变量节点数、最大递归深度、最大值长度。
- 收集 warning。

核心方法：

```java
public CompletableFuture<VariableCollectionResult> collect(...)
```

内部流程：

1. 创建 `CollectionState`。
2. 对 frame 调用 `collectChildren(frame, -1, "", false, state)`。
3. `collectChildren` 创建自定义 `ChildrenCompositeNode`。
4. 在 IDE application thread 上调用：

```java
container.computeChildren(node);
```

5. `ChildrenCompositeNode.addChildren(...)` 收到 debugger 暴露的子变量。
6. 对每个 child 调用 `collectValue(...)`。
7. `collectValue` 调用 `computePresentation(...)` 获取显示值。
8. 如果变量有 children 且未超过深度，则递归调用 `collectChildren(...)`。

重要实现细节：

- `ChildrenCompositeNode` 实现 `XCompositeNode`。
- `PresentationValueNode` 实现 `XValueNode`。
- 这两个接口本来主要由 IDE debugger UI 内部使用。当前插件为了复用通用变量树能力，做了轻量实现。
- 这个方案能跨语言，但对 JetBrains 平台版本变化比较敏感，后续升级 IDE 时需要重点验证。

### 5.5 写文件

文件：

```text
src/main/java/dev/codex/debugsnapshot/io/DebugSnapshotWriter.java
```

职责：

- 解析输出目录。
- 生成 session 文件名。
- 创建目录。
- 使用 Gson pretty print 写入 JSON。

输出目录解析规则：

1. `settings.outputPath` 为空：

```text
<projectBasePath>/.debug-variable-snapshots/
```

2. 项目没有 base path：

```text
<IDE system path>/debug-variable-snapshot/<project-name>/.debug-variable-snapshots/
```

3. 用户配置 `~`、`~/xxx`、`~\xxx`：
   展开到当前系统用户 home。

4. 用户配置相对路径：
   基于 project base path 解析。

5. 用户误填以 `.json` 或 `.jsonl` 结尾的文件路径：
   当前实现取其 parent directory 作为输出目录。

写入方式：

```java
Files.writeString(
    outputFile,
    GSON.toJson(sessionCapture) + System.lineSeparator(),
    StandardCharsets.UTF_8,
    StandardOpenOption.CREATE,
    StandardOpenOption.TRUNCATE_EXISTING
);
```

这意味着每次保存 snapshot 都会重写整个 JSON 文件。

### 5.6 设置持久化

文件：

```text
src/main/java/dev/codex/debugsnapshot/settings/DebugSnapshotSettings.java
```

职责：

- 保存插件配置。
- 实现 `PersistentStateComponent`。
- 使用 workspace file 存储。

注解：

```java
@State(
    name = "DebugVariableSnapshotSettings",
    storages = @Storage(StoragePathMacros.WORKSPACE_FILE)
)
```

含义：

- 设置是项目级的，不是全局 IDE 级。
- 配置会跟随当前项目 workspace。
- 旧版本用户已有配置时，新默认值可能不会覆盖旧配置。

默认设置：

```text
autoCaptureEnabled = true
autoCaptureMode = breakpoints
outputPath = ""
maxVariables = 200
maxValueLength = 2000
maxDepth = 3
blacklistEnabled = true
excludedVariables = 默认黑名单
whitelistEnabled = false
includedVariables = ""
showNotifications = true
```

默认黑名单：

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

### 5.7 设置 UI

文件：

```text
src/main/java/dev/codex/debugsnapshot/settings/DebugSnapshotConfigurable.java
```

职责：

- 提供 `Settings > Tools > Debug Variable Snapshot` 配置界面。
- 使用 Swing `GridBagLayout`。
- 实现 `Configurable`。

UI 项：

- 自动保存开关。
- 自动保存模式：
  - `Breakpoint pauses only`
  - `All pauses`
- 输出目录。
- 每次 snapshot 最大变量节点数。
- 最大值长度。
- 最大递归深度。
- 黑名单开关。
- 黑名单 patterns 文本框。
- 白名单开关。
- 白名单 patterns 文本框。
- 保存后通知开关。

### 5.8 Actions

文件：

```text
src/main/java/dev/codex/debugsnapshot/actions/SaveVariablesAction.java
```

职责：

- `Tools > Save Debug Variables`
- 只有当前项目有 suspended debug session 时才启用。
- 调用：

```java
DebugSnapshotService.getInstance(project).saveCurrentSnapshot(CaptureMode.MANUAL);
```

文件：

```text
src/main/java/dev/codex/debugsnapshot/actions/ToggleAutoCaptureAction.java
```

职责：

- `Tools > Auto Save Debug Variables`
- 直接切换 `settings.autoCaptureEnabled`。
- 切换后显示 notification。

### 5.9 通知

文件：

```text
src/main/java/dev/codex/debugsnapshot/ui/DebugSnapshotNotifier.java
```

职责：

- 封装 JetBrains notification。
- 使用 notification group：

```text
Debug Variable Snapshot
```

注意：

- `showNotifications` 只控制保存成功后的信息通知。
- 警告和错误仍可能显示，因为这些对用户排错很重要。

## 6. 数据模型与 JSON schema

当前 JSON 顶层模型是 `DebugSessionCapture`。

### 6.1 DebugSessionCapture

文件：

```text
src/main/java/dev/codex/debugsnapshot/model/DebugSessionCapture.java
```

字段：

```java
public String schemaVersion;
public String sessionStartedAt;
public String sessionStoppedAt;
public String projectName;
public String sessionName;
public String runProfileName;
public List<DebugSnapshot> snapshots = new ArrayList<>();
```

说明：

- `schemaVersion` 当前为 `"2"`。
- `sessionStartedAt` 使用 ISO offset datetime，例如 `2026-05-20T10:15:22.120+08:00`。
- `sessionStoppedAt` 在 session 停止时写入。debugger 异常退出或 IDE 关闭时可能为空。
- `snapshots` 保存本 session 内所有采集点。

### 6.2 DebugSnapshot

文件：

```text
src/main/java/dev/codex/debugsnapshot/model/DebugSnapshot.java
```

字段：

```java
public String schemaVersion;
public String capturedAt;
public String captureMode;
public String projectName;
public String sessionName;
public String runProfileName;
public String threadName;
public DebugLocation location;
public List<DebugVariable> variables;
public List<String> warnings;
```

说明：

- `schemaVersion` 当前为 `"1"`。
- `captureMode` 为 `"manual"` 或 `"auto"`。
- `location.line` 是 1-based 行号。
- `warnings` 存放采集过程中的非致命问题，例如超出最大节点数、超出递归深度、debugger 返回 too many children。

### 6.3 DebugLocation

文件：

```text
src/main/java/dev/codex/debugsnapshot/model/DebugLocation.java
```

字段：

```java
public String filePath;
public int line;
public int offset;
```

### 6.4 DebugVariable

文件：

```text
src/main/java/dev/codex/debugsnapshot/model/DebugVariable.java
```

字段：

```java
public String name;
public String type;
public String value;
public boolean hasChildren;
public boolean childrenTruncated;
public boolean truncated;
public List<DebugVariable> children;
```

说明：

- `name` 是 debugger 返回的变量名或字段名。
- `type` 来自 `XValuePresentation.getType()` 或 `setPresentation` 的 type 参数，可能为空。
- `value` 是 IDE 变量面板中的展示值。
- `hasChildren` 表示 debugger 声称该变量可展开。
- `childrenTruncated` 表示 children 未完整采集，常见原因是达到深度限制、debugger 返回错误或 too many children。
- `truncated` 表示 value 被截断，或 debugger 提供了 full value evaluator 但当前只保存短展示值。

### 6.5 JSON 示例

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
      "projectName": "demo",
      "sessionName": "Debug App",
      "runProfileName": "App",
      "threadName": "main",
      "location": {
        "filePath": "C:\\Users\\admin\\GolandProjects\\study\\main.go",
        "line": 42,
        "offset": 1380
      },
      "variables": [
        {
          "name": "user",
          "type": "main.User",
          "value": "{...}",
          "hasChildren": true,
          "childrenTruncated": false,
          "truncated": false,
          "children": [
            {
              "name": "Name",
              "type": "string",
              "value": "\"Ada\"",
              "hasChildren": false,
              "childrenTruncated": false,
              "truncated": false
            }
          ]
        }
      ],
      "warnings": []
    }
  ]
}
```

## 7. 自动记录设计

### 7.1 模式

设置字段：

```text
autoCaptureEnabled
autoCaptureMode
```

可选模式：

```text
breakpoints
all_pauses
```

默认：

```text
autoCaptureEnabled = true
autoCaptureMode = breakpoints
```

### 7.2 breakpoints 模式

目标行为：

如果用户在第 23 行和第 77 行设置断点：

- 命中第 23 行时记录。
- 从 23 行 step 到 24 行、25 行时不记录。
- 命中第 77 行时记录。

当前实现：

```java
XStackFrame frame = session.getCurrentStackFrame();
XSourcePosition position = frame != null ? frame.getSourcePosition() : session.getCurrentPosition();
return position != null && isAtEnabledLineBreakpoint(position);
```

`isAtEnabledLineBreakpoint` 遍历所有 breakpoint：

```java
XDebuggerManager.getInstance(project)
    .getBreakpointManager()
    .getAllBreakpoints()
```

只匹配：

- 类型是 `XLineBreakpoint`
- breakpoint 已启用
- file URL 相同
- 0-based line 相同

设计取舍：

- 优点：使用通用 XDebugger API，跨语言。
- 缺点：无法知道“这次暂停是否真的是该 breakpoint 导致”，只能判断当前位置是否恰好在启用的行断点上。
- 缺点：如果 step 回到一个已有断点行，也可能记录。
- 缺点：异常断点、方法断点、字段 watchpoint 不在此模式记录范围内。

### 7.3 all_pauses 模式

每次 `sessionPaused()` 都记录。

包括：

- 命中断点
- step over
- step into
- step out
- 手动 pause
- 其他 debugger 暂停原因

## 8. 变量过滤设计

### 8.1 pattern 格式

黑名单和白名单都使用同一套 matcher：

- 每行一个 pattern。
- 也支持逗号或分号分隔。
- 空白会 trim。
- 以 `#` 开头的 token 会忽略。
- 支持 `*` 和 `?` 通配符。
- 匹配变量名和完整路径。

例子：

```text
user
request.Headers
order.*
runtime.*
```

### 8.2 变量路径

采集器为嵌套字段构造路径：

```text
parent.child.grandChild
```

例如：

```text
request.Headers.Authorization
```

路径只反映 debugger 返回的层级名，不一定等于源语言表达式。

### 8.3 黑名单

字段：

```text
blacklistEnabled
excludedVariables
```

默认启用。

逻辑：

```text
如果 blacklistEnabled=true 且 name 或 path 匹配 excludedVariables，则跳过该变量及其子树。
```

黑名单在白名单之前判断。也就是说，一个变量如果命中黑名单，即使也命中白名单，也不会被保存。

### 8.4 白名单

字段：

```text
whitelistEnabled
includedVariables
```

默认关闭。

逻辑：

```text
如果 whitelistEnabled=false，所有未被黑名单排除的变量都可保存。
如果 whitelistEnabled=true，只保存白名单命中的变量。
```

为了支持嵌套路径，例如只保存：

```text
request.Headers.Authorization
```

采集器支持 bridge node：

- `request` 本身未命中白名单，但它是白名单目标的祖先，因此会被保留用于继续展开。
- `request.Headers` 同理。
- `request.Headers.Authorization` 命中白名单后，其子树会按规则保留。

对应代码：

```java
WhitelistDecision.captureSubtree()
WhitelistDecision.captureBridge()
WhitelistDecision.skip()
```

注意：

- bridge node 会出现在 JSON 中，因为没有它无法表达嵌套路径。
- bridge node 的子项仍受白名单继续约束。

## 9. 递归展开设计

### 9.1 采集入口

入口调用：

```java
collector.collect(
    frame,
    settings.maxVariables,
    settings.maxValueLength,
    settings.maxDepth,
    settings.blacklistEnabled,
    settings.excludedVariables,
    settings.whitelistEnabled,
    settings.includedVariables
)
```

### 9.2 深度定义

采集根 frame 的 parent depth 是 `-1`。

第一层变量 depth 是 `0`。

如果 `maxDepth = 3`：

- depth 0：顶层变量
- depth 1：顶层变量的字段
- depth 2：字段的字段
- depth 3：再下一层

当 `child.depth() >= maxDepth` 且变量还有 children 时，不再展开，设置：

```java
variable.childrenTruncated = true;
```

并添加 warning：

```text
Recursive depth limit reached; increase maxDepth to capture deeper fields.
```

### 9.3 变量节点数量限制

`maxVariables` 是单个 snapshot 的总变量节点数量上限，不是顶层变量数量。

每发现一个将要保存的变量节点，都会调用：

```java
state.tryAcquireVariable()
```

达到上限后跳过后续变量，并添加一次 warning：

```text
Variable node limit reached; increase maxVariables to capture more nested fields.
```

### 9.4 值长度限制

`maxValueLength` 控制 `value` 字符串最大长度。

超过后保存前缀并追加：

```text
...
```

同时设置：

```java
variable.truncated = true;
```

如果 debugger 提供 `XFullValueEvaluator`，即使短值没有超过长度，也会设置 `truncated = true`，表示还有完整值未展开保存。

### 9.5 异步与线程

XDebugger 的变量计算和展示计算通过 IDE application thread 调度：

```java
ApplicationManager.getApplication().invokeLater(..., ModalityState.any());
```

`DebugSnapshotService.saveCurrentSnapshot` 对整个采集设置了超时：

```java
.orTimeout(20, TimeUnit.SECONDS)
```

超时或异常时：

- 记录 IDE log。
- 手动保存模式下弹出 error notification。
- 自动保存模式下不打扰用户，只记录 log。

## 10. Session 文件设计

### 10.1 一次 debugger 一个文件

当 `XDebugProcess` 启动：

```java
processStarted(XDebugProcess debugProcess)
```

插件会调用：

```java
attachSessionListener(debugProcess.getSession())
```

然后立即创建 session 文件：

```java
ensureSessionFile(session, settings)
```

因此即使本 session 没有任何 snapshot，磁盘上也会有一个 JSON 文件，其中 `snapshots` 为空。

### 10.2 内存状态

每个 session 对应一个 `SessionFileState`：

```java
private static final class SessionFileState {
    private final Path outputFile;
    private final DebugSessionCapture sessionCapture;
}
```

`SessionFileState.append(snapshot)`：

1. 将 snapshot 添加到 `sessionCapture.snapshots`。
2. 调用 `write()`。
3. 返回 output file path。

`SessionFileState.finish()`：

1. 设置 `sessionStoppedAt`。
2. 调用 `write()`。

### 10.3 写入策略

当前每次追加 snapshot 都重写整个文件。

优点：

- 文件始终是完整 JSON。
- 即使中途打开文件也能读取。
- 实现简单。

缺点：

- snapshot 很多或变量树很大时性能一般。
- IDE 或系统崩溃时，理论上可能留下半写文件。
- 多进程或外部程序同时读写没有锁保护。

建议后续迭代：

- 写到临时文件，再 atomic move。
- 增加 `snapshotsCount` 或文件尾 metadata。
- 对超大 session 支持分片或 streaming JSON。

## 11. 跨语言与跨平台设计

### 11.1 跨语言

当前插件设计上跨语言。

原因：

- 插件依赖 `com.intellij.modules.platform`。
- 变量采集使用 `com.intellij.xdebugger` 通用 API。
- 不直接依赖 GoLand、Java debugger、PHP debugger 的私有类。

实际效果取决于具体 IDE 和语言插件：

- GoLand：Go map、`*map`、struct、slice、pointer 等通常可以通过变量面板展开，插件也就可以保存。
- IntelliJ IDEA Java：对象字段、数组、集合等取决于 Java debugger 暴露的 children。
- PhpStorm PHP：数组、对象等取决于 PHP debugger 暴露的 children。

如果某语言调试器在变量面板只能显示指针地址，不能展开真实值，插件也无法绕过它读取真实值。

### 11.2 跨平台

当前插件设计上跨平台。

原因：

- 运行在 JVM。
- 文件路径使用 `java.nio.file.Path`。
- home 展开只处理 Java `user.home`。
- 未使用 Windows 专属 API。

已知平台相关点：

- Windows 路径在 JSON 中会出现反斜杠转义。
- 输出文件名使用 `yyyy-MM-dd_HH-mm-ss`，避开 Windows 不允许的冒号。
- `~` 展开在 Windows、macOS、Linux 都依赖 `System.getProperty("user.home")`。

## 12. 手动验证清单

每次改动核心逻辑后，至少执行以下验证。

### 12.1 编译和打包

```powershell
.\gradlew.bat clean buildPlugin
```

通过标准：

- 命令成功。
- `build/distributions/debug-variable-snapshot-0.3.0.zip` 存在。

### 12.2 安装验证

在目标 IDE 中：

1. `Settings | Plugins | Install Plugin from Disk...`
2. 选择 zip。
3. 重启 IDE。
4. 确认 `Settings | Tools | Debug Variable Snapshot` 存在。
5. 确认 Tools 菜单中有：
   - `Save Debug Variables`
   - `Auto Save Debug Variables`

### 12.3 GoLand 验证

准备 Go 程序：

```go
package main

func main() {
    m := map[string]int{"a": 1, "b": 2}
    pm := &m
    user := struct {
        Name string
        Age  int
    }{"Ada", 36}
    _ = pm
    _ = user
    println("break here")
}
```

验证：

- 在 `println` 前设置断点。
- Debug 启动。
- 命中断点后检查 `.debug-variable-snapshots/variables_*.json`。
- 确认 `m`、`pm`、`user` 可保存。
- 如果变量面板能展开 map，JSON 中也应有 children。

### 12.4 断点模式验证

准备 100 行左右代码，在第 23 行和第 77 行设置断点。

设置：

```text
autoCaptureEnabled = true
autoCaptureMode = breakpoints
```

验证：

- 命中第 23 行，产生一个 snapshot。
- step 到第 24 行、第 25 行，不应新增 snapshot。
- continue 到第 77 行，应新增 snapshot。

注意：

- 如果 step 后当前位置仍在某个启用行断点所在行，当前实现可能记录。这是 source position 匹配方案的天然边界。

### 12.5 白名单验证

设置：

```text
whitelistEnabled = true
includedVariables = user.Name
```

验证：

- JSON 中应包含 bridge node `user`。
- `user.Name` 应存在。
- `user.Age` 不应存在。

### 12.6 黑名单验证

设置：

```text
blacklistEnabled = true
excludedVariables = user.*
```

验证：

- `user` 下的字段不应保存。
- 如果顶层变量名直接匹配，也应跳过整棵子树。

### 12.7 session 文件验证

验证：

- Debug 第一次启动生成 `variables_yyyy-MM-dd_HH-mm-ss.json`。
- 同一次 debug 多次暂停，仍写入同一个文件的 `snapshots` 数组。
- 关闭 debugger 后，文件中出现 `sessionStoppedAt`。
- 再次启动 debugger，创建新文件。

## 13. 常见问题与排查

### 13.1 插件不能安装，提示 build 不兼容

检查：

```text
build.gradle.kts -> sinceBuild
```

当前应该是：

```text
242
```

如果 zip 内的 `META-INF/plugin.xml` 仍是旧 build，执行：

```powershell
.\gradlew.bat clean buildPlugin
```

然后重新安装新 zip。

### 13.2 Go debug 报 unsupported architecture windows/i386

这是 Go/Delve 环境问题，不是插件问题。

GoLand debugger 要求 64 位 Go：

```powershell
go version
go env GOARCH GOROOT
```

期望：

```text
GOARCH=amd64
GOROOT=<64 bit Go path>
```

之前用户环境中曾出现：

```text
go version go1.24.9 windows/386
GOROOT=C:/Program Files (x86)/Go
```

这会导致 GoLand debug 失败。应安装 64 位 Go，并让 IDE 终端、运行配置和系统 PATH 都指向 64 位 Go。

### 13.3 JSON 文件没有变量

可能原因：

- 当前没有 suspended session。
- 当前 stack frame 为空。
- 白名单开启但没有命中变量。
- 黑名单过宽。
- 变量节点上限太小。
- 调试器本身没有暴露 children。

排查方式：

1. 关闭白名单。
2. 临时关闭黑名单。
3. 增大 `maxVariables` 和 `maxDepth`。
4. 在 IDE 变量面板中确认该变量是否能展开。

### 13.4 map 或 pointer 只显示地址

当前插件不绕过 debugger 读内存。如果 IDE 变量面板中只显示地址，插件也只能保存地址。

后续若要针对 Go 做更强实现，需要考虑 GoLand/Delve 私有 API 或外部 Delve 通信，这会明显降低跨语言和跨 IDE 兼容性。

### 13.5 自动记录太频繁

检查设置：

```text
Automatic capture = Breakpoint pauses only
```

如果是 `All pauses`，step over/step into 都会记录。

### 13.6 show notification 的作用

设置项 `Show notification after saving` 控制保存成功后的提示气泡。

开启后每次保存会显示类似：

```text
Saved 42 variable nodes to <path>
```

关闭后，成功保存不提示。错误和重要警告仍可能提示。

## 14. 已知风险

### 14.1 XDebugger 内部接口使用风险

`XCompositeNode` 和 `XValueNode` 通常由 JetBrains debugger UI 实现。当前插件自己实现它们，是为了无 UI 地复用变量树计算。

风险：

- 新版 JetBrains Platform 可能调整接口方法。
- 某些语言 debugger 可能假设 node 是 IDE 内部实现。
- 某些 debugger 可能需要 UI tree context 才能返回完整数据。

缓解：

- 继续保持实现尽量简单。
- 升级 IntelliJ Platform 或降低 sinceBuild 时运行 Plugin Verifier。
- 在 GoLand、IntelliJ IDEA、PhpStorm 至少各做一次手动验证。

### 14.2 异步采集时 session 状态变化

变量采集是异步的。采集过程中用户可能继续运行、停止 debugger 或关闭项目。

当前缓解：

- 采集完成回调中检查 `project.isDisposed()`。
- 采集超时 20 秒。
- session file 写入方法同步。

剩余风险：

- session 已停止但采集完成后仍可能尝试追加 snapshot。
- 当前 `ensureSessionFile` 可能在 session stop 后重新创建状态，如果极端竞态发生。

后续可改进：

- 在 `SnapshotContext` 中记录 session id/state。
- 回调中检查 session 是否仍存在于 `sessionFiles`。
- session stop 后拒绝新的 append。

### 14.3 大对象性能

大 map、大数组、深对象图可能导致：

- 采集慢。
- JSON 文件大。
- UI 或 debugger 响应变慢。

当前缓解：

- `maxVariables`
- `maxDepth`
- `maxValueLength`
- `orTimeout(20s)`

后续可改进：

- 分批采集。
- 支持每类容器的 children limit。
- 支持只保存命中白名单的完整路径，不保存无关 sibling。

### 14.4 JSON 写入不是原子操作

当前写入使用 `TRUNCATE_EXISTING`。

风险：

- IDE 崩溃或磁盘错误时文件可能不完整。

后续建议：

1. 写入 `variables_xxx.json.tmp`。
2. flush/close。
3. 使用 atomic move 替换正式文件。
4. 如果 atomic move 不支持，降级普通 replace。

### 14.5 旧配置覆盖新默认值

设置存储在 workspace file。用户升级插件后，已有项目里的设置可能保留旧值。

例如：

- 旧版本默认不是 `breakpoints`，升级后已有项目可能继续使用旧值。
- 旧版本没有白名单字段，字段为空时当前代码有 normalization。

后续建议：

- 增加 settings schema version。
- 在 `loadState` 后执行迁移。

## 15. 后续迭代建议

### 15.1 高优先级

- 增加 Plugin Verifier 任务，验证 242、243、251、252、253 等目标 IDE。
- 为 JSON 写入增加临时文件和 atomic move。
- 添加单元测试覆盖 pattern matcher、路径白名单 bridge、输出目录解析。
- 增加 session stop 后异步采集回写的防竞态保护。
- README 增加安装截图或更明确的 GoLand 使用步骤。

### 15.2 中优先级

- JSON schema 文档独立成 `docs/JSON_SCHEMA.md`。
- 设置项增加导入/导出。
- 保存时记录命中原因，例如 `pauseReason`、`breakpointMatched`。
- 每个 snapshot 增加递增序号 `snapshotIndex`。
- 支持用户选择是否在 session 开始时创建空文件，或首次 snapshot 时再创建。
- 通知中增加打开文件或打开目录 action。

### 15.3 低优先级

- 增加 tool window 展示最近保存的 snapshot。
- 支持对比两个 snapshot 的变量变化。
- 支持按线程、文件、行号过滤记录。
- 支持压缩历史 JSON。
- 支持导出为 Markdown 或 CSV。

### 15.4 针对 Go 的增强方向

如果后续明确只服务 GoLand，可以考虑 Go 专属增强：

- 调研 GoLand debugger 是否提供公开或稳定的扩展点。
- 调研 Delve DAP 是否能从插件侧安全读取变量。
- 对 Go map、slice、pointer 做更细粒度展示。

但这会带来代价：

- 降低跨语言能力。
- 可能依赖 GoLand 私有 API。
- 兼容性测试矩阵显著变大。

建议只有在通用 XDebugger API 无法满足核心需求时再走这条路线。

## 16. 给后续 AI 的开发流程建议

接手本项目时，建议按以下顺序工作：

1. 先读本文档。
2. 执行：

```powershell
rg --files
```

3. 重点阅读：

```text
src/main/java/dev/codex/debugsnapshot/DebugSnapshotService.java
src/main/java/dev/codex/debugsnapshot/capture/FrameVariableCollector.java
src/main/java/dev/codex/debugsnapshot/io/DebugSnapshotWriter.java
src/main/java/dev/codex/debugsnapshot/settings/DebugSnapshotSettings.java
src/main/java/dev/codex/debugsnapshot/settings/DebugSnapshotConfigurable.java
src/main/resources/META-INF/plugin.xml
```

4. 修改前确认目标：

- 是要保持跨语言，还是要针对 Go 做特殊优化。
- 是要保持 sinceBuild 242，还是可以提高最低版本。
- 是要优先稳定性，还是优先采集更多内部细节。

5. 修改后至少执行：

```powershell
.\gradlew.bat clean buildPlugin
```

6. 如果改到 XDebugger 采集逻辑，必须手动在真实 IDE 中验证。

7. 如果改到 JSON 结构，必须同步更新：

```text
README.md
docs/DESIGN.md
```

8. 如果改到 settings 字段，必须考虑旧配置迁移。

## 17. 修改守则

为了保持插件简单稳定，后续迭代建议遵守以下原则：

- 优先使用 JetBrains 公开 API。
- 不为了单一语言能力破坏跨语言基础，除非需求明确转向单语言。
- 所有可能导致大量变量展开的功能都必须有上限。
- JSON schema 变更要保留 `schemaVersion`。
- 任何新增设置都要有合理默认值。
- 文件名继续避免 Windows 非法字符。
- 写文件逻辑要考虑 IDE 崩溃和半写文件。
- 自动记录逻辑要尽量避免 step 操作产生大量重复 snapshot。
- UI 设置文案要短，不要把使用说明堆在界面里。

## 18. 当前“源码事实”摘要

如果只想快速恢复上下文，请记住这些事实：

- 插件版本是 `0.3.0`。
- `sinceBuild` 是 `242`。
- 每个 debug session 一个 JSON 文件。
- 文件名是 `variables_yyyy-MM-dd_HH-mm-ss.json`。
- 默认输出到项目 `.debug-variable-snapshots`。
- 默认自动记录开启。
- 默认自动记录模式是仅断点。
- 默认黑名单开启。
- 默认白名单关闭。
- 变量递归通过 XDebugger `computeChildren` 和 `computePresentation`。
- Go map 和 `*map` 是否能读真实值，取决于 GoLand 变量面板是否能展开。
- `showNotifications` 只控制成功保存后的通知。
- 当前没有自动化测试，改动后至少跑 `clean buildPlugin`，核心行为还要手动测。
