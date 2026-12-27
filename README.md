<p align="center">
  <img src="Web/site/assets/school-run.webp" width="245" alt="小鹭背着蓝色书包，抱着书跑向教学楼">
</p>

<h1 align="center">有课咩 · gdmuAYN</h1>

<p align="center"><strong>今日有课咩？问问小鹭。</strong></p>
<p align="center">给广东医科大学东莞、湛江两校区同学的开源 Android 应用，由学生独立开发。</p>

<p align="center">
  <a href="https://github.com/LZZLHY/gdmuAYN/releases/latest"><img src="https://img.shields.io/github/v/release/LZZLHY/gdmuAYN?label=Release&amp;color=ffcd48&amp;labelColor=242742" alt="最新稳定版"></a>
  <a href="https://gdmu.naiwa.org.cn/#download"><img src="https://img.shields.io/badge/Android-8.0%2B-bcebdc?labelColor=242742" alt="Android 8.0 及以上"></a>
  <a href="https://github.com/LZZLHY/gdmuAYN/actions/workflows/check.yml"><img src="https://github.com/LZZLHY/gdmuAYN/actions/workflows/check.yml/badge.svg?branch=main" alt="构建和测试"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-c5c4f8?labelColor=242742" alt="MIT 许可证"></a>
</p>

<p align="center">
  <a href="https://gdmu.naiwa.org.cn/#download"><img src="https://img.shields.io/badge/Android-官网下载-ffdc70?style=for-the-badge&amp;logo=android&amp;logoColor=ffdc70&amp;labelColor=242742" alt="官网下载 Android 版"></a>
  &nbsp;
  <a href="https://github.com/LZZLHY/gdmuAYN/releases/download/v0.5.6/gdmuAYN-0.5.6-android.apk"><img src="https://img.shields.io/badge/GitHub-下载_APK-bcebdc?style=for-the-badge&amp;logo=github&amp;labelColor=242742" alt="从 GitHub 下载 0.5.6 APK"></a>
</p>

<p align="center">
  <a href="https://github.com/LZZLHY/gdmuAYN/releases/tag/v0.5.6">0.5.6 更新说明与校验值</a> ·
  <a href="https://gdmu.naiwa.org.cn/">官网演示</a> ·
  <a href="docs/development.md">本地开发</a> ·
  <a href="CONTRIBUTING.md">参与贡献</a>
</p>

## 从早八到晚自习

出门前看一眼下一节课在哪栋楼，挑个空档约小组讨论，考试周再把考场和时间同步进日程。点一下首页的小鹭，它还会用粤语跟你打招呼。

<p align="center">
  <img src="Web/site/assets/today.webp" width="29%" alt="今天，查看上课时间与教室">
  &nbsp;
  <img src="Web/site/assets/week.webp" width="29%" alt="周课表，每节课标出起止时间">
  &nbsp;
  <img src="Web/site/assets/bells.webp" width="29%" alt="按校区核对作息和节次">
</p>
<p align="center"><sub>今日安排　·　周课表　·　校区作息　｜　界面均使用演示数据</sub></p>

- **课表与考试**　按周或按天查看课程，支持手动日程和课前提醒。选中没课的日子，顶部就会留空。两个校区均可自行设置作息。
- **成绩查询**　先看总评，再看学校开放的平时分和期末分。没有开放的分项不会推算。
- **评教助手**　查看评教进度，逐份核对问卷。请按真实体验在学校原页填写并自行提交。
- **登录与更新**　支持校方扫码和手机验证。正式版默认检查稳定通道，下载后校验安装包，由你确认安装。

## 把小鹭放到桌面上

在「我的 → 添加桌面小组件」选择课表日程或宿舍水电，支持 2×2、4×2 和 4×3。点小鹭可以翻看接下来的安排，或比较水电余量的变化。

<p align="center">
  <img src="Android/app/src/main/res/drawable-nodpi/widget_preview_agenda_large.webp" width="46%" alt="课表日程桌面组件，显示下一节课和后续日程">
  &nbsp;
  <img src="Android/app/src/main/res/drawable-nodpi/widget_preview_meter_large.webp" width="46%" alt="宿舍水电桌面组件，显示余量和最近 24 小时趋势">
</p>

首次使用水电功能时，在「我的 → 宿舍水电」选校区、楼栋、表计和房号。读数以显示的采集时间为准，充值请到学校缴费渠道办理。

## 安装与反馈

从[官网](https://gdmu.naiwa.org.cn/#download)或 [GitHub Releases](https://github.com/LZZLHY/gdmuAYN/releases/latest) 下载以 `.apk` 结尾的文件。两个入口的同版本安装包一致。正式版包名为 `cn.gdmuayn.campus`，与调试版独立，首次使用正式版需要在校方原页登录。

遇到问题或有新点子，可以在「我的 → 意见反馈」发送文字、截图或录屏。请先遮盖姓名、学号、成绩和验证码。涉及隐私或安全的问题请走[私下报告入口](SECURITY.md)。

## 从源码运行

用 Android Studio 打开 `Android`，保留同级的 `shared`。准备 JDK 21、Android SDK 36 和 Build Tools 35.0.0 后，可在仓库根目录运行以下命令。

```sh
cd Android
./gradlew :shared:jvmTest :app:testDebugUnitTest :app:assembleDebug
```

Windows 使用 `.\gradlew.bat`。调试包生成在 `Android/app/build/outputs/apk/debug/`，默认连接本机回环服务。没有后台也可以查看内置公开资料、管理手动日程。详见[开发文档](docs/development.md)。

| 目录 | 内容 |
| --- | --- |
| [Android](Android) | Kotlin 与 Jetpack Compose 客户端、桌面组件和本机学校登录 |
| [shared](shared) | Kotlin Multiplatform 课程、考试、成绩、校历和评教规则 |
| [Web/site](Web/site) | 静态官网、交互演示和下载入口 |
| [admin](admin) | Vue 3 与 TypeScript 编写的本机版本管理页和运营工作台 |
| [server](server) | Go 与 PostgreSQL 服务、校历与公告、水电查询、反馈和版本分发 |

## 数据与许可

有课咩是学生独立开发的非官方应用。学校认证和个人教务请求由设备直连校方。宿舍水电使用云端读数，知道房号的人也可查询。解除本机绑定会停止本机提醒，云端已激活的表计仍会持续采集和保存读数。

项目自有代码使用 [MIT 许可证](LICENSE)。第三方字体、Gradle Wrapper 等保留原许可，详见[第三方说明](THIRD_PARTY_NOTICES.md)。独立部署的水电采集器不包含在本仓库中。
