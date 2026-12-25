<div align="center">

<img src="docs/assets/mochi-banner.svg" alt="Mochi 老莫——你的 Android AI 伙伴" width="100%">

# Mochi · 老莫

**把 Android 手机变成你的 AI 伙伴：陪你聊天、安排日常、查资料、办事情。**

[**国内下载 APK**](https://cnb.cool/hi-mochi/hi-mochi/-/releases/tag/v1.0.33)
· [官网](https://gongpx20069.github.io/hi-mochi/zh-CN/) · [使用指南](https://gongpx20069.github.io/hi-mochi/zh-CN/wiki/)
· [观看介绍视频](https://www.bilibili.com/video/BV1u6aB6GEDD/)
· [English](README.md) · [简体中文](README.zh-CN.md)

**Android 8.0+ · 自选模型 · 无需注册 Mochi 账号**

[![CI](https://github.com/gongpx20069/hi-mochi/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/gongpx20069/hi-mochi/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/License-MIT-111827)](LICENSE)

</div>

## 快速开始

1. **安装老莫。** 下载[APK](https://cnb.cool/hi-mochi/hi-mochi/-/releases/tag/v1.0.33)，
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
3. **开始交流。** 打字或长按输入框说话，点击发送；
   切换到**陪伴**模式，叫一声 **“老莫老莫”** 即可语音交流。

唤醒需要陪伴页面在前台可见、屏幕解锁，不支持锁屏或后台唤醒。

## 老莫能做什么

| 你想做的事 | 老莫可以帮你 |
| --- | --- |
| 聊天与桌面陪伴 | 文字、语音交流，表情陪伴、全屏时钟、自定义性格 |
| 安排日常 | 管理日程、带日期的待办和提醒，定时执行 AI 任务，语音切换页面 |
| 持续跟进 | 商品降价、收到回复或公开 GitHub PR 合并后，通知你或继续处理任务 |
| 回忆过去 | 按需开启每日小记与回忆检索，找到之前聊过的事及原始消息 |
| 浏览与研究 | 阅读链接、手动浏览网页、比较商品、查豆瓣评分、研究美股七姐妹 |
| 处理文档 | 查找、起草和更新已授权的 [Notion](https://www.notion.com/help/notion-mcp)、[腾讯文档](https://docs.qq.com/open/auth/mcp.html)、[飞书云文档](https://open.feishu.cn/app)、[钉钉文档](https://mcp.dingtalk.com/) |
| 钉钉工作助手 | 一个技能、一次 [Workspace](https://github.com/DingTalk-Real-AI/dingtalk-workspace-cli) 登录连接文档、普通聊天记录与本人文字消息；需组织开启 CLI 权限，无需自建服务器。发送需您的指令或确认，语音确认也可以；暂不支持加密消息和后台实时收消息 |
| 出行与找店 | 结合[高德](https://console.amap.com/)和浏览器查询路线、天气、火车与航班信息、附近商家 |
| 操作手机 | 操作允许的应用，点歌、控制播放、调节媒体音量 |
| 处理文件 | 在对话或已绑定本人身份的渠道中上传文件、图片；开启工作区文件工具后读取、编辑文本，保存、分享结果或发送到绑定渠道。PDF、Office 文件仅保存、不解析；钉钉暂不支持发送 HTML、纯文本文件 |

> “总结一下这个网页。” · “提醒我明天下午三点赴约。” · “附近有什么咖啡店？”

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

### 消息渠道（预览）

**渠道**独立于技能和工具：可添加多个自行命名的飞书、钉钉或微信连接，
共用主 Agent 和带来源标签的对话历史。仅接收已绑定本人的私聊，本机请求优先，
结果回复到原会话。配置及平台前提见[渠道指南](docs/architecture/CHANNELS.md)。
真实账号与设备验收仍待完成；Android 后台接收不保证持续在线。

## 可选扩展

主应用已包含聊天、语音、日程和浏览器，只有需要额外能力时才安装扩展。

| 集成 | 附加能力 | 获取 |
| --- | --- | --- |
| 米家 | 通过「智能家居」技能控制选定设备、执行场景、查看摄像头事件图片（非直播） | [米家扩展](https://cnb.cool/hi-mochi/hi-mochi/-/releases/download/v1.0.33/Mochi-Mijia-Extension-v1.0.33.apk) |
| AgentLink | 向已授权的电脑工作区发送编程任务，继续共享聊天 | [Android 应用与电脑端 Bridge](https://github.com/gongpx20069/android-agent-link) |
| WorkBuddy（预览） | 让电脑上的 WorkBuddy 执行任务、继续对话，并将成果文件取回手机 | [下载扩展](https://cnb.cool/hi-mochi/hi-mochi/-/releases/download/v1.0.33/Mochi-WorkBuddy-Extension-v1.0.33.apk) · [配置指南](https://gongpx20069.github.io/hi-mochi/zh-CN/wiki/capabilities/#workbuddy-extension) |
| Termux | 执行本机 Shell 命令，查看输出 | [Termux 扩展](https://cnb.cool/hi-mochi/hi-mochi/-/releases/download/v1.0.33/Mochi-Termux-Extension-v1.0.33.apk) + [Termux](https://github.com/termux/termux-app#installation) |
| WebDAV 文件（预览） | 在授权目录中查找、读写和传输文件 | [WebDAV 扩展](https://cnb.cool/hi-mochi/hi-mochi/-/releases/download/v1.0.33/Mochi-WebDAV-Extension-v1.0.33.apk) |
| Home Assistant | 连接已有的 Home Assistant MCP 服务端，选择要使用的工具 | [Home Assistant 扩展](https://cnb.cool/hi-mochi/hi-mochi/-/releases/download/v1.0.33/Mochi-HomeAssistant-Extension-v1.0.33.apk) |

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
