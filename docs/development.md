# 本地开发

## Android 与共享逻辑

使用 JDK 21、Android SDK Platform 36 和 Build Tools 35.0.0。Android Studio 打开 `Android` 后会同时载入上一级目录中的 `shared`。可以用环境变量 `ANDROID_HOME` 指向 SDK，或在 `Android/local.properties` 设置本机路径。

```sh
cd Android
./gradlew :shared:jvmTest :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

在 Windows PowerShell 将 `./gradlew` 换为 `.\gradlew.bat`。调试版默认使用 `http://127.0.0.1:18781`。需要自己的 HTTPS 服务时，用 `-PcampusApi=https://campus.example.org` 修改构建参数。学校登录仍在校方原页完成。个人成绩和课表无需转发到该服务。

常规开发先用合成数据。部分设备测试会修改应用数据或要求预置本地服务，请在独立模拟器中按需运行。不要在已登录个人账户的手机上批量运行仪器测试。

普通 release 构建默认关闭直装更新。复核 0.5.6 官网版的编译配置时，在 `Android` 目录执行以下命令。它生成未签名的 APK，不会上传或发布。正式签名由维护者单独保管，个人构建不能覆盖官网安装包。

```sh
./gradlew :app:testReleaseUnitTest :app:assembleRelease -PcampusDirect=true -PcampusApi=https://gdmu.naiwa.org.cn
```

## 官网

在仓库根目录执行 `node tools/preview-website.cjs`，打开 [本机预览](http://127.0.0.1:18945/)。预览服务只返回空发布通道。退出时按 Ctrl+C。`Web/site` 可由任意静态服务器提供，真实下载需要同源版本接口。站内二维码和官网链接指向上游项目，部署自己的站点时请一并替换。

## Vue 与 Go

使用 Node.js 22、npm、Go 1.24 或更高版本。以下命令都从仓库根目录运行。前端先构建两个界面，Go 再将生成的资源嵌入二进制。构建产物不跟踪进 Git。

```sh
npm --prefix admin ci
npm --prefix admin run build:all
go -C server mod verify
go -C server test ./...
go -C server vet ./...
go -C server build ./...
```

## 本地公共服务

需要 Docker Compose 和前面生成的管理页面。复制 `server/.env.example` 为 `server/.env`，为其中两个变量分别生成随机的本地数据库密码。不要使用学校密码或提交该文件。

```sh
cd server
docker compose up --build -d
curl http://127.0.0.1:18781/healthz
curl http://127.0.0.1:18781/readyz
```

启动时由服务初始化本地 PostgreSQL 表，再尝试获取校方公开校历和公告。`/healthz` 表示进程可用。首次同步成功前，`/readyz` 可能返回 503。结束时执行 `docker compose down` 即可保留本地数据库卷。

## 独立管理台

`server/cmd/console` 和 `admin/console` 构成独立的管理服务。默认 Compose 只启动公共服务与数据库。运行管理服务前须配置自己的管理域名、同源校验、独立数据库角色和身份验证材料。示例主机名为 `admin.example.test`。公开版保留数据库迁移脚本，不包含上游账号、部署配置、私钥和激活材料。

在自有隔离数据库内，先初始化 `server/schema.sql`，再由数据库所有者按顺序核对并应用 `server/deploy/console` 下的 `access.sql`、`device-access.sql`、`trusted-browser.sql` 和 `feedback.sql`。安装脚本要求的角色、权限和环境变量见各文件。控制台入口对运行时配置的读取见 `server/cmd/console/main.go`。运行全栈单元测试无需真实管理账号或真实教务数据。

## 宿舍水电

公开仓库包含 Android 界面、查询服务、管理工作台和数据库脚本。独立采集器另行部署，不随本仓库提供。未接入读数来源时请用合成数据验证。先完成管理角色配置，再按顺序核对 `server/deploy/utilities` 下的 `access.sql`、`charts.sql`、`schedule.sql` 和 `demand.sql`。仅在隔离的自有数据库中操作，连接凭据不要写入源码。
