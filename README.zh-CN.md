<div align="center">

<img src="docs/assets/mochi-banner.svg" alt="Mochi 老莫——你的 Android AI 伙伴" width="100%">

# Mochi · 老莫

**把 Android 手机变成你的 AI 伙伴：陪你聊天、安排日常、查资料、办事情。**

[**国内下载 APK**](https://cnb.cool/hi-mochi/hi-mochi/-/releases/tag/v1.0.34)
· [官网](https://gongpx20069.github.io/hi-mochi/zh-CN/) · [使用指南](https://gongpx20069.github.io/hi-mochi/zh-CN/wiki/)
· [观看介绍视频](https://www.bilibili.com/video/BV1u6aB6GEDD/)
· [English](README.md) · [简体中文](README.zh-CN.md)

**Android 8.0+ · 自选模型 · 无需注册 Mochi 账号**

[![CI](https://github.com/gongpx20069/hi-mochi/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/gongpx20069/hi-mochi/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/License-MIT-111827)](LICENSE)

</div>

## 快速开始

1. **安装老莫。** 下载 [APK](https://cnb.cool/hi-mochi/hi-mochi/-/releases/tag/v1.0.34)，
   大多数手机选 `arm64-v8a`，不确定选 `universal`。升级时覆盖安装，不要先卸载。
2. **连接模型。**

   **LLM 模型：** 打开**设置 > AI 连接**。
   **推荐魔搭 ModelScope，可用免费 API 额度入门：**
   [注册或登录](https://modelscope.cn/)并[绑定阿里云账号](https://www.modelscope.cn/docs/accounts/aliyun-binding-and-authorization) →
   [获取该账号的 Access Token](https://modelscope.cn/my/myaccesstoken) 并粘贴 →
   从下拉列表选择推荐模型；也可到[模型库](https://modelscope.cn/models)选择后自定义填写。

   **语音模型：推荐讯飞。** 在[语音听写控制台](https://console.xfyun.cn/services/iat)创建或选择 WebAPI 应用，
   开通**语音听写（流式版）**后，获取该应用的 AppID、APIKey 和 APISecret，
   在**设置 > 语音与唤醒**中填写，保存并选用该账号；也可使用内置 Android 系统语音，无需额外密钥。
   还可以选用[豆包语音或 Azure Speech](https://gongpx20069.github.io/hi-mochi/zh-CN/wiki/speech/)。
3. **开始交流。** 打字或长按输入框说话，点击发送；
   切换到**陪伴**模式，叫一声 **“老莫老莫”** 即可语音交流。

唤醒需要陪伴页面在前台可见、屏幕解锁，不支持锁屏或后台唤醒。

## 老莫能做什么

直接告诉老莫你想办什么事，不必先研究该用哪个工具。

| 试着这样说 | 老莫可以帮你 |
| --- | --- |
| “我写东西，你陪我聊会儿。” | 打字或语音交流，自定义性格，开启桌面表情陪伴和全屏时钟 |
| “这张图里的两款产品有什么区别？” | 上传图片或拍照，交给支持图片的模型分析，再继续追问 |
| “做个饮水记录器，每点一次加 200 毫升。” | 在[工坊](https://gongpx20069.github.io/hi-mochi/zh-CN/wiki/capabilities/#lab)做一个能离线使用的小应用，随时查看当天总量 |
| “给饮水记录器加个撤销按钮。” | 直接改进现有小应用，保留之前的记录 |
| “打开音乐应用，搜一下轻音乐，先别播放。” | 在你允许的应用里[搜索、点击和滚动](https://gongpx20069.github.io/hi-mochi/zh-CN/wiki/capabilities/#app-control)；也可通过媒体控制点歌、控制播放和调节音量 |
| “明天下午三点提醒我赴约，每天早上整理一份简报。” | 管理日程、待办和提醒，定时执行 AI 任务，用语音切换页面 |
| “这个公开的 GitHub PR 合并后，告诉我改了什么。” | 按条件跟进公开 PR、支持网页上的商品降价或收到的回复 |
| “上次这件事，我们是怎么说的？” | 按需开启每日小记与回忆检索，找到旧对话和原始消息 |
| “比较一下这几个链接里的商品。” | 阅读链接、浏览网页、比较商品，也能查豆瓣评分、研究美股七姐妹 |
| “周末去哪里玩？附近有没有咖啡店？” | 结合[高德](https://console.amap.com/)和浏览器查询路线、天气、火车、航班和附近商家 |
| “把这些想法整理成一篇文档。” | 查找、起草和更新已授权的 [Notion](https://www.notion.com/help/notion-mcp)、[腾讯文档](https://docs.qq.com/open/auth/mcp.html)、[飞书云文档](https://open.feishu.cn/app)和[钉钉文档](https://mcp.dingtalk.com/) |
| “找一下钉钉里那段讨论，帮我拟个回复。” | 登录一次 [DingTalk Workspace](https://github.com/DingTalk-Real-AI/dingtalk-workspace-cli) 即可查普通聊天记录、处理文档，并按你的指令或确认发送文字 |
| “整理成文本文件，再发给我。” | 在对话或本人绑定的渠道上传附件；开启工作区文件工具后可读写文本，保存、分享结果或发送到绑定渠道 |
| “我能在微信里找你吗？” | 从本人绑定的飞书、钉钉或符合条件的个人微信账号，通过[消息渠道](https://gongpx20069.github.io/hi-mochi/zh-CN/wiki/channels/)继续同一段对话 |

**工坊：** 点底部「工坊」里的 **+**，说出想做的小应用。想改功能，点「更多 → 让 Mochi 修改」。

**应用操作：** 在「工具 → 应用操作」选好应用，解锁手机后从 Mochi 前台发起。每轮最多 5 个不同应用，切换需确认。可在悬浮窗暂停、接手或停止；接手后在原应用点「继续」。

**日程：** 在对话或陪伴页顶部，紧挨「浏览」。

**使用限制：** 钉钉工作助手需要组织开启 CLI 权限，无需自建服务器；可语音确认发送，不支持加密消息或后台实时收消息。
PDF 和 Office 文件仅保存、不解析；钉钉暂不支持发送 HTML 和纯文本文件。

在**技能**和**工具**中按需开启能力，缺少的配置会直接提示。
还可以从 **skills.sh 技能市场**安装社区技能，或添加 MCP、HTTPS REST 工具。
商品与出行研究不代下单或预订；股票研究不构成投资建议。

## 按需连接服务

### LLM 模型

在**设置 > AI 连接**中配置，选择支持工具调用的模型；预设会填写地址，也支持其他 OpenAI 兼容 API。

| 供应商 | 官方配置入口与文档 |
| --- | --- |
| **魔搭 ModelScope · 推荐** | [Access Token](https://modelscope.cn/my/myaccesstoken) · [模型库](https://modelscope.cn/models) |
| Groq | [API Key](https://console.groq.com/keys) · [模型文档](https://console.groq.com/docs/models) |
| OpenAI | [API Key](https://platform.openai.com/api-keys) · [API 文档](https://developers.openai.com/api/docs) |
| Azure OpenAI | [创建资源](https://portal.azure.com/#create/Microsoft.CognitiveServicesOpenAI) · [接入文档](https://learn.microsoft.com/azure/ai-foundry/openai/) |
| DeepSeek | [API 文档](https://api-docs.deepseek.com/) |
| Kimi | [获取 API Key](https://platform.kimi.com/docs/get-api-key) |
| GLM | [API 文档](https://docs.bigmodel.cn/cn/guide/develop/openai/introduction) |
| MiniMax | [国内 API 文档](https://platform.minimax.cn/docs/api-reference/text-openai-api) |
| Agnes-AI | [API 文档](https://wiki.agnes-ai.com/en/docs/overview) |

### 语音模型

在**设置 > 语音与唤醒**中配置，保存并选用语音账号；云端语音播报需单独开启。

| 供应商 | 官方配置入口与文档 |
| --- | --- |
| **讯飞 · 推荐** | [获取凭据](https://console.xfyun.cn/services/iat) · [语音听写文档](https://www.xfyun.cn/doc/asr/voicedictation/API.html) |
| 豆包语音 | [获取语音 API 密钥](https://console.volcengine.com/speech/new/setting/apikeys) · [识别与合成配置](https://gongpx20069.github.io/hi-mochi/zh-CN/wiki/speech/#doubao) |
| Azure Speech | [创建资源](https://portal.azure.com/#create/Microsoft.CognitiveServicesSpeechServices) · [快速开始](https://learn.microsoft.com/azure/ai-services/speech-service/get-started-speech-to-text) |
| Android 系统语音 | 内置，无需额外 API 密钥 |

豆包使用火山引擎新版语音控制台的 API Key。语音识别需开通录音文件识别极速版；
如需云端朗读，还要单独开通 Seed TTS 2.0，默认音色为 Vivi。

### 消息渠道（预览）

**渠道**独立于技能和工具：可添加多个自行命名的飞书、钉钉或微信连接，
共用主 Agent 和带来源标签的对话历史。仅接收已绑定本人的私聊，本机请求优先，
结果回复到原会话。配置及平台前提见[渠道指南](docs/architecture/CHANNELS.md)。
真实账号与设备验收仍待完成；Android 后台接收不保证持续在线。

## 可选扩展

主应用已包含聊天、语音、日程和浏览器，只有需要额外能力时才安装扩展。

| 集成 | 附加能力 | 获取 |
| --- | --- | --- |
| 耳机助手（预览） | 用耳机原生助理手势一问一答。在「工具 → 扩展」配置；首次授权需解锁，支持的设备也可锁屏使用。会更改手机的默认助理。 | [发布页](https://github.com/gongpx20069/hi-mochi/releases)中提供的同版本 `Mochi-Headset-Extension` APK |
| 米家 | 通过「智能家居」技能控制选定设备、执行场景、查看摄像头事件图片（非直播） | [米家扩展](https://cnb.cool/hi-mochi/hi-mochi/-/releases/download/v1.0.34/Mochi-Mijia-Extension-v1.0.34.apk) |
| AgentLink | 向已授权的电脑工作区发送编程任务，继续共享聊天 | [Android 应用与电脑端 Bridge](https://github.com/gongpx20069/android-agent-link) |
| WorkBuddy（预览） | 让电脑上的 WorkBuddy 执行任务、继续对话，并将成果文件取回手机 | [下载扩展](https://cnb.cool/hi-mochi/hi-mochi/-/releases/download/v1.0.34/Mochi-WorkBuddy-Extension-v1.0.34.apk) · [配置指南](https://gongpx20069.github.io/hi-mochi/zh-CN/wiki/capabilities/#workbuddy-extension) |
| Termux | 执行本机 Shell 命令，查看输出 | [Termux 扩展](https://cnb.cool/hi-mochi/hi-mochi/-/releases/download/v1.0.34/Mochi-Termux-Extension-v1.0.34.apk) + [Termux](https://github.com/termux/termux-app#installation) |
| WebDAV 文件（预览） | 在授权目录中查找、读写和传输文件 | [WebDAV 扩展](https://cnb.cool/hi-mochi/hi-mochi/-/releases/download/v1.0.34/Mochi-WebDAV-Extension-v1.0.34.apk) |
| Home Assistant | 连接已有的 Home Assistant MCP 服务端，选择要使用的工具 | [Home Assistant 扩展](https://cnb.cool/hi-mochi/hi-mochi/-/releases/download/v1.0.34/Mochi-HomeAssistant-Extension-v1.0.34.apk) |

Mochi 扩展使用匹配版本、相同签名的 APK，按**工具**页引导连接。
米家为非官方集成；Termux 是完整 Shell，**不是沙箱**。

## 隐私与控制

- **本地优先，不等于完全离线。** 历史和设置保存在手机上，必要的上下文与工具结果会发送给所选模型；云端语音由对应服务处理。
- **权限由你决定。** 应用操作需要无障碍权限，播放器访问需要通知使用权；每日小记与回忆检索默认关闭。
- **保护凭据。** 密钥使用 Keystore 加密存储；连接分享链接包含 API 凭据使用权限，只发给可信的人。
- **谨慎开启操作能力。** 浏览器和 Termux 可不经逐次审批执行；停止老莫不会撤销修改，也不一定停止已提交的任务。

语音效果、应用兼容性和后台任务时间受设备与服务影响，不要将关键提醒完全依赖于老莫。

## 帮助

[反馈问题](https://github.com/gongpx20069/hi-mochi/issues) ·
[文档](docs/README.md) · [从源码构建](docs/DEVELOPMENT.md) ·
[参与贡献](CONTRIBUTING.md) · [MIT 许可](LICENSE)
