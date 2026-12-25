<div align="center">

<img src="docs/assets/mochi-banner.svg" alt="Mochi — your Android AI companion" width="100%">

# Mochi

**Your Android AI companion for conversations, daily plans and getting things done.**

[**Download APK**](https://github.com/gongpx20069/hi-mochi/releases/latest)
· [Website](https://gongpx20069.github.io/hi-mochi/) · [Wiki](https://gongpx20069.github.io/hi-mochi/wiki/)
· [Watch introduction (Chinese)](https://www.bilibili.com/video/BV1u6aB6GEDD/)
· [English](README.md) · [简体中文](README.zh-CN.md)

**Android 8.0+ · Your choice of model · No Mochi account required**

[![CI](https://github.com/gongpx20069/hi-mochi/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/gongpx20069/hi-mochi/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/License-MIT-111827)](LICENSE)

</div>

## Get started

1. **Install** the [latest APK](https://github.com/gongpx20069/hi-mochi/releases/latest).
   Most phones use `arm64-v8a`; choose `universal` if unsure. Update in place without uninstalling.
2. **Connect your models.**

   **LLM:** open **Settings > AI connections**.
   **We recommend Groq for its free API tier:** [sign in](https://console.groq.com/),
   [get an API key](https://console.groq.com/keys), then choose a
   [Tool Use model](https://console.groq.com/docs/models).

   **Speech:** we recommend **iFlytek**. In the [Voice Dictation console](https://console.xfyun.cn/services/iat),
   create/select a WebAPI app and enable **Voice Dictation (Streaming)**.
   Copy that app's AppID, APIKey and APISecret into **Settings > Speech and wake**,
   then save and select the account. Or use built-in Android speech without an extra key.
3. **Chat or talk.** Type or hold the input to dictate, then tap Send.
   Switch to **Companion** and say **“Hi Mochi”** for hands-free conversation.

Wake listening requires Companion to be visible with the screen unlocked.

## What you can do

| You want to… | Mochi can help |
| --- | --- |
| Chat or keep a desk companion | Text and voice conversations, expressions, full-screen clock, customizable personality |
| Organize your day | Calendar events, dated todos, reminders, recurring AI tasks and voice navigation between screens |
| Follow up | Get notified or continue a task when a price drops, a reply arrives or a public GitHub PR merges |
| Recall earlier conversations | Optional Daily journal and Memory Recall with links to original messages |
| Research and browse | Read links, browse manually, compare products, check Douban ratings and research the Magnificent Seven |
| Work with documents | Find, draft and update authorized [Notion](https://www.notion.com/help/notion-mcp), [Tencent Docs](https://docs.qq.com/open/auth/mcp.html), [Feishu](https://open.feishu.cn/app) and [DingTalk](https://mcp.dingtalk.com/) documents |
| DingTalk Workspace | One Skill and [Workspace](https://github.com/DingTalk-Real-AI/dingtalk-workspace-cli) login for documents and ordinary chat history/personal text messages; organization CLI access required, no personal server needed. Sending requires your instruction or confirmation, including voice. Encrypted messages and background subscriptions are not supported |
| Plan a trip | Research routes, weather, trains, flights and nearby businesses with [Amap](https://console.amap.com/) and the browser |
| Use phone apps | Operate allowed apps, request music, control playback and adjust media volume |
| Work with files | Upload files/images in Chat or owner-bound Channels; enable Workspace Files Tools to read/edit text, save/share results, or send files to a bound Channel. PDF/Office files are stored, not parsed; DingTalk cannot send HTML/text files |

> “Summarize this page.” · “Remind me tomorrow at three.” · “Find a nearby café.”

Enable the **Skills** and **Tools** you need; the app shows any missing setup.
Browse the **skills.sh market** for community Skills, or add MCP and HTTPS REST tools.
Shopping and travel research do not place orders or bookings; stock research is not financial advice.

## Connect your services

### LLM Models

Configure in **Settings > AI connections**. Choose a tool-capable model;
presets fill in the endpoint. Other OpenAI-compatible APIs are also supported.

| Provider | Official setup links |
| --- | --- |
| **Groq · Recommended** | [API key](https://console.groq.com/keys) · [Models](https://console.groq.com/docs/models) |
| ModelScope | [Access Token](https://modelscope.cn/my/myaccesstoken) · [Model library](https://modelscope.cn/models) |
| OpenAI | [API key](https://platform.openai.com/api-keys) · [API guide](https://developers.openai.com/api/docs) |
| Azure OpenAI | [Create resource](https://portal.azure.com/#create/Microsoft.CognitiveServicesOpenAI) · [Guide](https://learn.microsoft.com/azure/ai-foundry/openai/) |
| DeepSeek | [API guide](https://api-docs.deepseek.com/) |
| Kimi | [API key guide](https://platform.kimi.com/docs/get-api-key) |
| GLM | [API guide](https://docs.bigmodel.cn/cn/guide/develop/openai/introduction) |
| MiniMax | [China API guide](https://platform.minimax.cn/docs/api-reference/text-openai-api) |
| Agnes-AI | [API guide](https://wiki.agnes-ai.com/en/docs/overview) |

### Speech Models

Configure in **Settings > Speech and wake**. Save and select your speech account;
cloud voice replies are a separate opt-in.

| Provider | Official setup links |
| --- | --- |
| **iFlytek · Recommended** | [Get credentials](https://console.xfyun.cn/services/iat) · [Speech dictation guide](https://www.xfyun.cn/doc/asr/voicedictation/API.html) |
| Doubao Speech | [Get a Speech API key](https://console.volcengine.com/speech/new/setting/apikeys) · [Speech recognition and synthesis setup](https://gongpx20069.github.io/hi-mochi/wiki/speech/#doubao) |
| Azure Speech | [Create resource](https://portal.azure.com/#create/Microsoft.CognitiveServicesSpeechServices) · [Quick start](https://learn.microsoft.com/azure/ai-services/speech-service/get-started-speech-to-text) |
| Android system speech | Built in; no extra API key |

### Messaging channels (preview)

**Channels** is separate from Skills and Tools: connect multiple user-named
Feishu, DingTalk or WeChat accounts to the same Main Agent and source-tagged Chat.
Owner-bound private messages queue behind local requests; replies return to the
original chat. Setup and platform prerequisites are in the
[Channels guide](docs/architecture/CHANNELS.md). Real-account/device acceptance
is still pending; Android reception is not an always-on service.

## Optional extensions

Chat, voice, planner and browser work in the base app. Add only what you need.

| Integration | What it adds | Get it |
| --- | --- | --- |
| Mi Home | Use Smart Home to control selected devices, run scenes and view camera event images—not live video | [Mijia extension](https://github.com/gongpx20069/hi-mochi/releases) |
| AgentLink | Send coding tasks to authorized desktop workspaces and continue shared chats | [Android app and desktop Bridge](https://github.com/gongpx20069/android-agent-link) |
| WorkBuddy (preview) | Run tasks on your computer, continue conversations and save results to your phone | [WorkBuddy extension](https://github.com/gongpx20069/hi-mochi/releases) · [Setup guide](https://gongpx20069.github.io/hi-mochi/wiki/capabilities/#workbuddy-extension) |
| Termux | Run local shell commands and inspect their output | [Termux extension](https://github.com/gongpx20069/hi-mochi/releases) + [Termux](https://github.com/termux/termux-app#installation) |
| WebDAV Files (preview) | Find, read, edit and transfer files in an allowed folder | [WebDAV extension](https://github.com/gongpx20069/hi-mochi/releases) |
| Home Assistant | Connect to an existing Home Assistant MCP server and choose which tools to use | [Home Assistant extension](https://github.com/gongpx20069/hi-mochi/releases) |

Use matching, same-signed Mochi extension APKs and follow the connection guide in **Tools**.
Mi Home is an unofficial integration. Termux is a full shell, **not a sandbox**.

## Privacy and control

- **Local-first, not fully offline.** History and settings stay on your phone; necessary
  context and tool results go to your chosen model. Cloud speech uses its selected service.
- **You choose access.** App control requires accessibility permission; player access
  requires notification access. Daily journal and Memory Recall start off.
- **Protect credentials.** Keys use Keystore-backed encryption. Share connection links
  only with trusted people: they include access to API credentials.
- **Enable actions carefully.** Browser and Termux actions can run without per-action
  approval. Stopping Mochi does not undo changes or necessarily stop submitted jobs.

Voice, app compatibility and background timing depend on your device and services.
Do not rely on Mochi for critical alerts.

## Help

[Report an issue](https://github.com/gongpx20069/hi-mochi/issues) ·
[Documentation](docs/README.md) · [Build from source](docs/DEVELOPMENT.md) ·
[Contribute](CONTRIBUTING.md) · [MIT License](LICENSE)
