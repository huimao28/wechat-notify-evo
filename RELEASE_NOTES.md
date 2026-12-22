# v1.2.0-beta.3

这是 `v1.2.0-beta.3` 预发布版，聚焦精简底部导航结构、解除本地记录条数硬上限，以及替换为 Google 设置风格的横向推拉页面过渡动效；完整包含 `v1.2.0-beta.2` 全部功能、R8 瘦身与修复。

## 导航与页面结构

- **底部导航精简为 3 个 Tab**：仅保留 **首页**、**AI助手**、**设置**，界面更清爽聚焦。
- **「消息记录」与「关于」改为独立二级页面**：
  - 记录页从首页入口进入（右上角记录图标、「累计 X 条」胶囊或「查看全部会话」），进入后自动隐藏底栏并显示返回箭头，点击会话继续进入详情页；
  - 关于页从设置页底部的「关于」入口进入，自动隐藏底栏并支持标准返回箭头与系统返回手势。

## 本地记录与上限策略

- **消息记录页直接显示全部**：移除顶部「今天 / 7天 / 30天」时间筛选与条数栏，进入即展示全部已捕获会话与完整消息历史（首页仍保留「今日消息」实时概况）。
- **保留条数上限改为默认无限制、支持自定义**：移除写死的 `5000` 条硬上限；在「设置 → 隐私与本地记录 → 保留条数上限」中可在 `无限制`、`5000`、`10000`、`50000` 之间选择，或输入任意正整数自定义上限，设置有限上限时自动清理超出部分最早记录。

## 页面动效升级

- **替换为 Google 设置风格横向推拉动画（去淡入淡出）**：
  - 全应用导航栈（首页 → 记录 → 详情、设置 → 关于/诊断/AI Provider）与设置页二级分类统一采用 Emphasized Decelerate 不透明横向推入/视差退回动画（新页从右全幅滑入、下层页 25% 视差退后，返回反向滑出，支持预测式返回）；
  - 底部 3 个主 Tab 切换改为无淡入淡出的瞬切，响应更干脆。

---

# v1.2.0-beta.2

这是 `v1.2.0-beta.2` 预发布版，重点修复 `beta.1` 中 AI 助手键盘弹出挤压与顶部胶囊压字的布局 Bug，并全面深化首页、消息记录与 AI 助手的 Material 3 Expressive 视觉层级；完整包含 `v1.2.0-beta.1` 全部功能、R8 瘦身与修复。

## UI 布局 Bug 修复

- **修复 AI 助手键盘弹出时页面被压扁、输入框消失的问题**：去除 `Scaffold` 的 `safeDrawing` 与内层 `imePadding` 叠加导致的双倍键盘安全区，改为单一 `WindowInsets.navigationBars.union(WindowInsets.ime)`；软键盘弹出时自动收起底部导航栏，让对话区与底部输入框始终完整贴合在键盘上方。
- **修复顶部范围/模型胶囊与筛选标签过矮压字的问题**：移除高度固定在 `32dp` 的默认 `AssistChip` / `FilterChip`，替换为自适应高度、上下留白充裕的 Material 3 Expressive 圆角胶囊（顶部选择器最小高度 `42dp`，范围/记录筛选胶囊最小高度 `40dp`），避免中文字符和大字体被上下裁切。
- **修复首页与记录页底部双倍安全区留白**：统一使用 `WindowInsets.statusBars`，悬浮提问栏与导航栏衔接更自然；首页悬浮栏由固定高度改为 `heightIn(min = 60.dp)`，适配大字体缩放。

## Material 3 Expressive 视觉优化

- **主题与导航**：完善深浅色五层 `surfaceContainer` 层次与更有力的标题字距/字重；底部导航升级为 Material 3 Expressive 紧凑导航栏并统一功能图标。
- **首页概况卡升级**：顶部日期 + `DisplaySmall` 问候 + 圆形 tonal 快捷入口；32dp 大圆角今日卡片新增「监听运行中」状态胶囊与累计条数徽章，内部展示最近最多 3 个活跃会话（彩色首字头像 + 活跃时间 + 条数胶囊，点击直达详情）；新增横向「快捷提问」胶囊条，点一下直接跳转 AI 助手并自动提问。
- **AI 助手与记录页精修**：实色区分范围胶囊（`secondaryContainer`）与模型胶囊（`tertiaryContainer`）；空态快捷提问改为带图标徽章的圆角卡片；AI 回复气泡新增模型标识头、主色列表圆点、左侧引用竖线与圆角复制/分享胶囊；消息记录与详情页全面卡片化。

## 完整继承 v1.2.0-beta.1

- 保留多轮自然语言问答、直发模式、Chat Completions / Responses API 流式 SSE 输出与 JSON 自动降级、内置 Markdown 渲染及切 Tab 不丢对话。
- 保留 R8 代码与资源瘦身（正式签名 `app-release.apk` 约 2.1 MB）。
- 保留关闭 CallStyle 不再误伤普通消息进化、AI 上下文可读时间戳/同时间戳会话不丢失、繁中与英文微信来电/服务号识别等修复。

---

# v1.2.0-beta.1

这是 `v1.2.0-beta.1` 预发布版，聚焦极简首页与多轮对话式 AI 助手升级、R8 安装包瘦身，以及 CallStyle 与多语言识别修复。

## 首页与 AI 助手升级

- **极简概况首页**：顶部日期与时段问候 + 右上角快捷入口；中央大圆角卡片展示今日捕获消息数、活跃会话数与最近活跃会话（点击直达详情），权限或本地记录未开启时支持就地引导/一键开启；底部新增悬浮「询问消息助手」胶囊栏。
- **多轮对话式 AI 助手**：支持自然语言连续追问（如“今天谁找过我？”“提取待办”“有没有漏回的？”），并保留空态快捷提问卡片。
- **直发模式与透明范围控制**：默认自动选中“今天”范围内全部非排除会话，提问直接联网发送；顶部胶囊实时显示当前范围与模型，点击可展开底部面板精细筛选时间范围/会话或直接切换 Provider 与具体模型，随时可点右上角「原文」预览脱敏上下文。
- **流式输出与 Markdown 渲染**：OpenAI-compatible Chat Completions 与 Responses API 均支持 SSE 流式打字机输出（服务端返回普通 JSON 时自动降级），内置轻量 Markdown 渲染（标题、加粗、行内代码、列表与引用），支持停止生成、失败重试、复制/分享，且切换 Tab 不会打断或丢失当前对话。

## 体积优化（R8 瘦身）

- 正式构建开启 R8 代码混淆/裁剪与资源压缩（`isMinifyEnabled = true`、`isShrinkResources = true`），新增 `proguard-rules.pro` 保护枚举、Room 数据库、ViewModel 与崩溃行号；正式签名的 `app-release.apk` 体积由约 21 MB 降至约 **2.1 MB**。

## 问题修复

- **修复关闭 CallStyle 开关误伤普通消息进化的问题**：关闭通话 CallStyle 后仅跳过通话镜像（保留微信原生来电通知），不再拦截普通聊天通知进化与记录。
- **修复 AI 上下文构建问题**：消息时间戳改为可读的本地时间（`yyyy-MM-dd HH:mm`）；修复同时间戳多会话分组键冲突导致静默丢失会话的问题；按最终分组输出严格控制 50,000 字符上限。
- **繁中与英文微信兼容**：补全繁体中文与英文微信的来电/通话中关键词、来电人名提取与服务号标题识别。

---

# v1.1.1

这是 v1.1.1 正式稳定版，聚焦 Android Auto 车机显示、设置体验重构与 AI Provider 可靠性。

## Android Auto / 车机

- 新增 **兼容动作三态模式**：自动（默认，连接车机时开启、断开时关闭）、始终开启、始终关闭。
- 使用官方 `CarConnection` 感知连接状态；不轮询、不新增前台服务。
- 修复车机消息卡片不显示正文的问题：补充 AndroidX MessagingStyle 兼容元数据（与 Telegram 等应用相同结构），语音朗读与屏幕显示保持一致。
- 修复车机连接/断开时批量静默重发旧通知、被部分车机显示为空卡片的问题。
- 同步会话未读计数字段，与通知 number 一致。

## 设置页重构

- 采用 Material 3 Expressive 的 Google 设置风格：首页分类 + 二级页面。
- 首页提供设置搜索、彩色分类图标（不受动态取色影响）与权限状态摘要。
- 二级页面去除重复标题，直接呈现设置项；支持系统返回手势。
- 修复 Switch/RadioButton 的重复点击与无障碍语义。

## 通知与通话

- 通知栏折叠阈值调整为 **3 个会话**：3 个及以上折叠为统一摘要，降到 2 个恢复独立通知。
- 微信通话状态机稳定化：来电去重、接通后不降级、计时起点固定、结束时延迟清理。
- 修复 Android Auto 自动切换监听器生命周期与状态去重。

## AI Provider

- 修复手动添加模型重复时必然失败的问题：重复添加现为幂等无操作。
- 修复 API Key 未配置时刷新模型报模糊错误的问题。
- Provider 操作失败现在显示具体原因（HTTP 状态、Key 缺失、模型重复、配置错误）；包含凭据形态的文本仍被过滤，不显示在界面。

## 兼容性

- 不要求新的系统权限；侧载与现有 Google U 版本兼容。
- 通知监听、进化通知、CallStyle、气泡与 Android Auto 行为边界与 v1.1.0 一致。

---

# v1.1.0

这是 v1.1.0 正式稳定版，聚焦微信通知进化与微信语音/视频通话的系统 CallStyle 体验。

## 微信通话 CallStyle

- 新增 **通话 CallStyle 开关**，默认开启；关闭后保留微信原生通话通知，不再发布镜像 CallStyle。
- 微信来电识别支持 `CATEGORY_CALL`、VoIP 渠道、CallStyle 字段、语义 Action、通知文案和双通知状态切换。
- 来电阶段显示接听/拒接按钮；微信未公开真实操作时，按钮通过可见跳板 Activity 打开微信通话界面，规避 Android 后台启动限制。
- 接通后切换为静音的 ongoing CallStyle，避免系统默认来电铃声继续响。
- ongoing CallStyle 恢复系统通话计时器，计时起点优先使用微信原通知时间。
- CallStyle 来电使用系统默认电话铃声；来电和通话中使用独立通知渠道。
- 微信原始通知始终保留，通话结束后清理 CallStyle 镜像，避免影响微信原生接听流程。

## 通话头像与显示

- 优先使用微信 CallStyle、largeIcon 和 extras 中的头像。
- 增加同用户同名会话头像兜底。
- 新增私有持久化头像缓存：最多 200 个，90 天自动过期；即使进程重启也可继续匹配来电者头像。
- 从来电文案提取真实联系人名称，例如 `huimao邀请你语音通话` 显示为 `huimao`，不再显示 `WeChat`。
- 头像跨包资源会转换为本应用拥有的 Bitmap，改善 SystemUI 兼容性。

## 通知进化

- 保留多会话 MessagingStyle、统一摘要、直接回复、已读入口、气泡和 Android Auto 兼容能力。
- 保留 OpenAI-compatible Chat Completions / Responses、多 Provider、模型管理与本地配置能力。
- 保留通知监听器连接恢复、可选前台保活和诊断日志。

## 限制说明

- 微信不同版本可能不公开接听、拒接或挂断 PendingIntent；未公开时第三方只能打开微信通话界面，不能保证自动接听或自动挂断。
- CallStyle 与系统胶囊的具体视觉由 Android SystemUI 和设备厂商决定。
- 应用不接管微信媒体、麦克风、音频路由，也不注册虚假的 Telecom 通话。

---


- Pixel/AOSP 上即使微信只发布普通来电通知，也生成系统 `Notification.CallStyle` 外观。
- “接听”代理按钮打开微信真实来电页面，不保证自动接通；“拒绝”仅关闭代理 CallStyle，不会真正拒接微信来电。
- 微信原通知始终保留作为可靠兜底；若微信未来公开真实操作，则优先使用真实接听/拒绝入口。
- 微信原通知结束时同步撤销代理 CallStyle。

---

# v1.1.0-beta.11

- Pixel/AOSP 上微信未公开接听/拒绝操作时，保留微信自己的普通来电通知。
- `[语音通话]`、`[视频通话]` 不再被进化成 MessagingStyle 聊天消息，也不写入本地聊天记录。
- 只有微信同时公开真实接听与拒绝 PendingIntent 时才启用 CallStyle。

---

# v1.1.0-beta.10

- 修复微信来电操作只有图标、没有按钮文字时无法识别的问题：现按 Android `ANSWER_CALL`、`DECLINE_CALL`、`HANGUP_CALL` 语义动作提取。
- 增强 CallStyle 操作缺失诊断日志。

---

# v1.1.0-beta.9

这是统一会话折叠与微信 CallStyle 的组合预发布版，可从 beta.8 直接覆盖安装。

## 统一会话折叠

- 严格按当前活跃未读会话数判断：超过 3 个（即至少 4 个）时，发布单个“微信通知进化”摘要并统一折叠；0–3 个时不发布摘要，各会话独立显示。
- 单聊、群聊、服务号共用同一通知 group key 和稳定 summary ID，不按消息条数或未读计数判断。
- InboxStyle 最多列出 5 条本地已有的会话标题与最后消息，按最后时间倒序；点击摘要安全打开微信主页，无法打开时回退到本应用，不触发会话学习。
- 第 4 个会话到来时立即建立摘要；降回 3 个、清空或移除会话时立即取消摘要。
- 启动/监听连接时 reconcile：清理旧 `900001/900002/900003` 摘要，并将现有会话通知刷新到统一分组。
- 保留每个 child 原有频道/会话频道、MessagingStyle、气泡、shortcut、自动学习及消息记录行为。SystemUI 展现由系统决定，AOSP 标准分组语义正确，厂商界面可能不同。

## 完整继承 beta.7

- 完整保留 Minis 风格多 Provider、OpenAI-compatible Chat Completions/Responses、模型刷新、Keystore Key 保护及幂等迁移。
- 完整保留 beta.8 及之前版本全部功能、修复、许可与隐私边界。

## 类原生系统通话通知

- Android 12 及以上识别微信来电后，使用公开的 `Notification.CallStyle` 发布系统标准来电通知。
- 支持来电阶段的接听/拒绝，以及通话阶段的挂断样式；按钮仅转发微信原通知公开提供的 `PendingIntent`。
- 识别标准 CallStyle 字段、通话类别、公开操作按钮、通话渠道与微信来电文本。
- 微信原始来电通知始终保留，代理操作不完整或发布失败时安全放行，不影响原生接听入口。
- 微信通知结束时同步撤销 CallStyle；监听器断开时清理残留通话通知。
- 不接管微信媒体、麦克风或音频路由，也不注册虚假的 Telecom 通话。

## 实验边界

- 微信不同版本可能不公开接听、拒绝或挂断 `PendingIntent`；字段不完整时不会显示代理 CallStyle。
- 实际视觉由 Pixel/AOSP SystemUI 与 Android 版本决定。
- 本版本不代替微信全屏来电界面，也不申请 `USE_FULL_SCREEN_INTENT`。

---

# v1.1.0-beta.7

这是完整的 Minis 风格 Provider 重写预发布版，可从 beta.6 直接覆盖安装；beta.6 的 Navigation Tab 崩溃与 Provider/API Key 保存热修复继续保留。

## Provider 重写

- 独立的 Provider 列表、创建向导、详情、模型管理与 Quick Test 页面。
- 多 Provider、多模型使用稳定 ID，切换、保存与默认选择更可靠。
- OpenAI-compatible 同时支持 Chat Completions API 与 Responses API。
- Base URL 可配置，并可选择自动追加 `/v1`；支持主动刷新远端模型列表。
- 旧单 Provider 配置与 API Key 无损、幂等迁移；Key 继续由 Android Keystore 加密且不回显。
- 保留 beta.6 的五 Tab Navigation 修复、Room 异步保存状态与 Key 擦除修复。

## 真实支持边界

- 仅支持 **OpenAI-compatible** HTTP API（Chat Completions / Responses）。
- 不支持 Gemini native API、Anthropic native API 或 OAuth 登录；相关服务仅在提供 OpenAI-compatible 端点时可用。

## 版权与许可

- Provider 配置交互与仓储设计参考并改编自 **OpenMinis**，源码内保留对应声明。
- 项目代码与 GPL 覆盖材料采用 **GPL-3.0-only**；APK 内含 `LICENSE`、`NOTICE`、`THIRD_PARTY_NOTICES.md`。
- 微信 launcher 图标/商标素材不按 GPL 授权，权利归腾讯和/或相关权利人，仅用于兼容识别；不声称授权、关联或认可。

---

# v1.1.0-beta.6

这是 v1.1.0-beta.5 的 Navigation 与 Provider/Key 热修复版，支持直接覆盖安装，**包含 beta.5 的全部 Provider、GPL 法律文件与微信 launcher 图标恢复功能**。

## 热修复

- 修复 Navigation 3 切换 Tab 时空 back stack 导致的崩溃。
- 修复 Provider/API Key 通过 Room 在主线程保存失败。
- Provider 操作明确展示运行中、成功与错误状态。
- 修复 Key 擦除后被旧状态恢复的问题；API Key 不进入 Compose `SavedState`。

## 完整继承 beta.5

- 保留 OpenMinis 风格多实例 Provider 管理、Keystore 加密密钥、旧配置幂等迁移与 Provider 选择总结。
- 保留 GPL-3.0-only 项目迁移及 APK 内 `LICENSE`、`NOTICE`、`THIRD_PARTY_NOTICES.md` 法律文件。
- 保留 beta.4 恢复的微信 launcher 图标及 adaptive icon 引用；不改通知 `smallIcon`、会话头像或气泡头像逻辑。
- 继续包含 beta.2 CarConnection 真实连接检测、beta.1 本地记录/隐私优先 AI 总结与五 Tab 界面，以及 v1.0.20.1 气泡学习热修复。

## 版权与许可边界

- 项目代码与 GPL 覆盖材料继续采用 **GPL-3.0-only**。
- 恢复的微信 launcher 图标/商标素材不按 GPL 授权，权利归腾讯和/或相关权利人；仅用于兼容性识别。
- 本项目不声称获得腾讯或其他权利人的授权、关联、赞助或认可。完整边界说明见 APK 内及仓库文件。

---

# v1.1.0-beta.5

这是 Provider 新增/编辑流程修正版，**包含 beta.4 的微信 launcher 图标恢复，以及 beta.3 的全部多 Provider 与 GPL 功能**。

## Provider 编辑器修复

- 修复点击“新增 Provider”按钮无响应的问题。
- 编辑器明确区分 `Create`、`Edit`、`Closed` 状态，新增“取消”“保存”“保存并设为默认”操作。
- 配置存在未保存修改时禁用连接测试，避免测试内容与已保存配置不一致。
- API Key 不进入 Compose `SavedState`，降低敏感信息被状态持久化的风险。

## 完整继承 beta.4 / beta.3

- 保留 beta.4 恢复的原微信 launcher 图标及 adaptive icon 引用；不改通知 `smallIcon`、会话头像或气泡头像逻辑。
- 保留 beta.3 的 OpenMinis 风格多实例 Provider 管理、Keystore 加密密钥、旧配置幂等迁移与 Provider 选择总结。
- 保留 GPL-3.0-only 项目迁移及 APK 内 `LICENSE`、`NOTICE`、`THIRD_PARTY_NOTICES.md` 法律文件。
- 继续包含 beta.2 CarConnection 真实连接检测、beta.1 本地记录/隐私优先 AI 总结与五 Tab 界面，以及 v1.0.20.1 气泡学习热修复。

## 版权与许可边界

- 项目代码与 GPL 覆盖材料继续采用 **GPL-3.0-only**。
- 恢复的微信 launcher 图标/商标素材不按 GPL 授权，权利归腾讯和/或相关权利人；仅用于兼容性识别。
- 本项目不声称获得腾讯或其他权利人的授权、关联、赞助或认可。使用者与再分发者应自行确认用途并取得所需许可。
- 完整边界说明见 APK 内及仓库中的 `NOTICE`、`THIRD_PARTY_NOTICES.md` 与 `LICENSE`。
