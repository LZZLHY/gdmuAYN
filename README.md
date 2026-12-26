<p align="center">
  <img src="Web/site/assets/school-run.webp" width="320" alt="小鹭背着蓝色书包，抱着书跑向教学楼">
</p>

<h1 align="center">有课咩 · gdmuAYN</h1>

<p align="center"><strong>今日有课咩？问问小鹭。</strong></p>
<p align="center">给广东医科大学同学的开源校园应用，支持东莞、湛江两个校区。</p>
<p align="center">
  <a href="https://gdmu.naiwa.org.cn/">访问官网</a> ·
  <a href="https://gdmu.naiwa.org.cn/#download">查看下载状态</a> ·
  <a href="docs/development.md">本地开发</a> ·
  <a href="CONTRIBUTING.md">一起贡献</a> ·
  <a href="LICENSE">MIT</a>
</p>

## 一天怎么用

早上先看桌面小组件，下一节课的时间和教室就在上面。课间切到周课表，找一段空闲时间安排小组讨论。到了考试周，再把教务系统里的考试时间和考场同步到日程里。

<p align="center">
  <img src="Web/site/assets/today.webp" alt="今日安排示例" width="26%">
  &nbsp;&nbsp;
  <img src="Web/site/assets/week.webp" alt="带起止时间的周课表示例" width="26%">
  &nbsp;&nbsp;
  <img src="Web/site/assets/feedback.webp" alt="意见反馈示例" width="26%">
</p>

以上是 Android 界面，使用演示数据。项目由学生独立开发，与校方无隶属关系。

- **课表与考试**　按校区核对作息，支持周视图、日视图、课前提醒、考试同步和手动日程。
- **成绩与分项**　优先展示总评。学校开放时可查看平时分和期末分，不推算未公开的分数。
- **评教助手**　查看校方任务与进度，在本机核对问卷。正式填写和提交由本人在学校原页完成。
- **意见反馈**　可附截图和录屏。管理员在独立工作台中处理问题及建议。
- **版本更新**　直装版可检查新版本、展示更新说明并校验下载文件。安装由用户确认。

## 从源码运行

克隆后，用 Android Studio 打开 `Android` 目录。请保留同级的 `shared` 目录。需要 JDK 21、Android SDK 36 和 Build Tools 35.0.0。也可以在项目根目录执行以下命令。

```sh
cd Android
./gradlew :shared:jvmTest :app:testDebugUnitTest :app:assembleDebug
```

Windows 使用 `.\gradlew.bat`。调试包生成在 `Android/app/build/outputs/apk/debug/`。调试构建默认连接本机回环服务。安卓模拟器可通过 `adb reverse tcp:18781 tcp:18781` 使用开发机的公开资料服务。没有后台也能编译应用、查看内置公开资料并管理手动日程。

## 仓库结构

| 目录 | 用途 |
| --- | --- |
| [Android](Android) | Kotlin 与 Jetpack Compose 客户端，包含桌面组件和本机学校登录 |
| [shared](shared) | Kotlin Multiplatform 课程、考试、成绩、校历和评教规则 |
| [Web/site](Web/site) | 静态官网、交互演示和下载状态 |
| [admin](admin) | Vue 3 与 TypeScript 编写的本机版本管理页和运营工作台 |
| [server](server) | Go 与 PostgreSQL 服务、反馈收件、版本分发和管理 API |

[详细构建步骤](docs/development.md) 包含前端构建、Go 测试、数据库和官网预览。Android 是目前可用的客户端。仓库不附安装包，公开版本以官网显示为准。

## 数据与许可

学校认证和个人教务请求由设备直连校方。项目服务器只承担公共资料、版本分发和用户主动提交的反馈。反馈或报错前，请遮盖姓名、学号、成绩、登录凭据和验证码。涉及隐私或安全问题时，请先阅读 [安全说明](SECURITY.md)。

项目自有代码使用 [MIT 许可证](LICENSE)。第三方字体、Gradle Wrapper 等保留原许可，详见 [第三方说明](THIRD_PARTY_NOTICES.md)。
