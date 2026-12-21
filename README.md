# 乐传XR

PICO 空间应用：把同一局域网里「头显 ↔ 电脑」之间的文件互传做成一块可用的空间面板，并支持把截图 / 录屏自动归档到指定电脑或网络存储（NAS、WebDAV 网盘、FTP / SFTP）。

**拍完即传**：在头显里截的图、录的屏，一落盘就自动上传到你勾选的那台电脑、或那个 NAS / 网盘上，不用再按一次「发送」。勾了哪台就传到哪台的指定目录，两台各自记各自的目录，不勾就是不传。

- 包名：`com.wenzhu.picotransferspatial`
- 版本：5.6（versionCode 56）
- 平台：Android Spatial（PICO Spatial SDK 6.3.4）
- 语言：Kotlin + Jetpack Compose for Spatial
- 配套电脑端：https://github.com/wenzhu1201/lezhuan-pc

![首屏：电脑互传 / NAS 存储 / 网盘 WebDAV / FTP / SFTP 四个入口，两台电脑在线；右上角「界面大小」四档可调，字号跟着放大](docs/screenshots/home.jpg)

## 功能

**局域网互传**

- UDP 8898 广播自动发现电脑端，2 秒一次；点一行即选中目标
- 全盘文件选择器：图片 / 录屏真实缩略图，APK、3D 模型（vrm / glb / gltf / fbx / obj / pmx）、文档、压缩包、音频按类型分块显示
- 保留子目录结构（`X-Relpath`），支持整文件夹收发
- HTTP 8899，被占用时自动退到 8890–8893，广播里带真实端口

**自动上传（拍完即传）**

- 头显里截一张图、录一段屏，文件一落盘就自动推到你在面板里勾选的那一个目标上，不用再点「发送」
- 目标可以是某台电脑，也可以是任意一个网络存储（NAS / 网盘）
- 每台电脑各自记住保存目录；离开局域网时自动排队，回到同一网络后补传（队列上限 500）

![拍完即传：每台电脑各存各的目录（这台存到 D:\Pico传输\展示图），下面一行就是刚上传完的那张截图；也可以选「传到 NAS / 网盘」或「不自动上传」](docs/screenshots/auto-upload.jpg)

**网络存储**

- WebDAV（坚果云、群晖、极空间、Alist）
- SMB / CIFS（局域网 NAS，SMB1–SMB3.1.1）
- FTP、SFTP
- 每种都可单独设置「存到哪个目录」，配置与目录本地持久化

**目录可从头显改**

- 直接浏览电脑的盘符与文件夹，点进去选一个目录即可改电脑端保存位置；选位置时可以当场在电脑上新建文件夹
- 电脑端重启后仍生效（写在电脑端配置文件里）

![保存位置与文件管理：点「更改」就能把头显收到的文件改存到电脑上任意文件夹；文件管理里能新建文件夹、重命名、移动](docs/screenshots/spatial-window.jpg)

## 工程结构

```
app/src/main/java/com/wenzhu/picotransferspatial/
├── Main.kt                     入口：DefaultWindowContainer + 主题
├── content/
│   ├── HomePage.kt             首页：设备列表 / 自动上传 / NAS 卡片 / 各子页
│   └── ManagerScreen.kt        传输管理
├── net/
│   ├── Hub.kt                  UDP 发现 + 手写 HTTP/1.1 + 推拉与端口回退
│   ├── AutoSend.kt             自动上传：目录监听、队列、目标持久化
│   ├── PcFolder.kt             与电脑端对话：读 / 改保存目录（/api/config、/api/ls）
│   ├── Remote.kt               网络存储目标模型与本地存储
│   ├── RemoteFs.kt             WebDAV / SMB / FTP / SFTP 四个实现
│   ├── FileBrowser.kt          全盘浏览与缩略图
│   ├── FileOps.kt              复制 / 移动 / 删除等本地操作
│   └── LocalFiles.kt           MediaStore 扫描
└── platform/
    ├── SpatialApplication.kt   空间应用入口
    └── LaunchActivity.kt       启动 Activity
```

## 构建

要求 JDK 17 及以上，Android SDK 35。

```bash
# 本地调试
./gradlew assembleDebug

# 发布（产出 app/build/outputs/apk/release/app-release-unsigned.apk）
./gradlew assembleRelease
```

Windows 用 `gradlew.bat`。release 未配置签名，构建产物为 unsigned，由发布平台统一签名。

安装到设备：

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell appops set com.wenzhu.picotransferspatial MANAGE_EXTERNAL_STORAGE allow
adb shell am start -n com.wenzhu.picotransferspatial/.platform.LaunchActivity
```

## 权限

| 权限 | 用途 |
| --- | --- |
| `INTERNET` / `ACCESS_WIFI_STATE` / `CHANGE_WIFI_MULTICAST_STATE` | 局域网发现与传输 |
| `READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO` / `READ_MEDIA_AUDIO` | 读取截图、录屏、音频 |
| `MANAGE_EXTERNAL_STORAGE` | 全盘浏览文件；首次使用需在系统设置里为本应用打开「所有文件访问」 |

## 与电脑端的协议

电脑端（同名桌面程序）跑同一套协议：

| 用途 | 接口 |
| --- | --- |
| 发现 | UDP 8898，JSON `{"app":"picotransfer","id","name","port","kind"}` |
| 收文件 | `PUT /upload?name=&rel=`，头 `X-Filename` / `X-Relpath` |
| 状态 | `GET /api/state`、`GET /api/info`、`GET /api/ping` |
| 读保存目录 | `GET /api/config` |
| 改保存目录 | `POST /api/config?dir=<绝对路径>`（目录不存在会自动创建） |
| 列电脑文件夹 | `GET /api/ls?path=<绝对路径>`（空参数返回盘符与常用文件夹） |
| 新建文件夹 | `POST /api/mkdir?parent=<绝对路径>&name=<名字>`（重名自动加 `(1)(2)`） |

## 已知限制

- SFTP 未在真实 NAS 上做完整联调（WebDAV / SMB / FTP 已用真实服务端验证：列目录、建目录、上传 200 KB 文件全部通过）
- 百度网盘、夸克、115 没有公开直连 API，需先在 NAS 或电脑上用 Alist 挂成 WebDAV，再在应用里填 WebDAV 地址
- 网络存储的账号密码在设备本地做混淆保存（XOR + Base64），不是强加密

## 更新记录

### 5.6（versionCode 56）

- **四个类型改成横排一行**：截图 / 录屏 / 相机照片 / 相机录像四格并排，不再一列往下堆，卡片变矮，右边也不空一大段
- 每格左边一个勾、下面写着这一类还剩几个没传；点格子就是勾上 / 取消，勾选照样存本地

### 5.5（versionCode 55）

- **一键上传改成「勾选 + 一个按钮」**：截图 / 录屏 / 相机照片 / 相机录像四项各有一个勾，勾上的才传，没勾的一个都不动；勾选状态存在本地，下次打开还是你勾的那几项
- 底部仍然只有一个「一键上传」按钮，点一次把勾上的几类一起传完，按拍摄时间从早到晚排
- 每一行右边照样写着这一类还剩几个没传，点一下行就是勾上 / 取消

### 5.4（versionCode 54）

- **「一键上传」拆成四个按钮**：截图 / 录屏 / 相机照片 / 相机录像各自一行、各自一个「一键上传」，想补哪类点哪类，互不干扰；左边直接写着这一类还剩几个没传
- **按日期分文件夹升级成「日期 + 类型」两层**：打开后结构是 `2026-12-21/截图/`、`2026-12-21/录屏/`、`2026-12-21/相机照片/`、`2026-12-21/相机录像/`。自动上传和一键上传都按这个结构落盘，电脑和 NAS / 网盘都一样
- **默认窗口顶到系统上限**：`2700×1800` dp（= 5400×3600 像素，等于 PICO 允许的最大容器），一打开就是满幅大窗，不用再拉右下角
- **按钮文案只叫「一键上传」**：去掉了「都传过了 / 还有 N 个没传」的尾巴，数量挪到左边的说明行

### 5.3（versionCode 53）

- **去掉「离线补传」**：自动上传只负责「在同一个局域网里，拍完立刻传」这一件事。不在网络里拍的东西不再排队等，也不会回连后把几天前的积压翻出来重推（上一版会把 12.18–12.21 攒的 16 个录屏一次性推过去）
- **新增「相册一键上传」按钮**：手动把相册里所有还没传过的截图、录屏、相机照片、相机录像一次传上去，按拍摄时间从早到晚排；按钮上直接显示「还有 N 个没传」，传完自动变成「都传过了」。同样遵守「按日期分文件夹」开关
- 台账继续保留：传过的不重传，一键上传只捡没传过的

### 5.2（versionCode 52）

- **「传过没传过」改成持久化台账**：每个文件按「大小 + 修改时间」记一笔，传成功就记账，存在本地，重启、断电、清进程都不丢。所以不会再出现「传过的又传一遍」或者算不清哪些没传
- **新增「按日期分文件夹」开关**（默认关）：打开后自动上传的文件会放进 `2026-12-21` 这种以**拍摄日期**命名的子文件夹，电脑和 NAS / 网盘都按这个规则；关着就是原来的样子，直接放保存目录。补传老文件时也按它自己那天归日，不会全塞进「今天」
- 首页自动上传卡片里显示「已记账 N 个文件，传过的不再重复传」，能直接看到台账生效
- 配套电脑端做了重复判定：同名同大小直接跳过，补传不会在电脑上堆出「xxx (1).jpg」副本

### 5.1（versionCode 51）

- **初始窗口改成大窗口**：默认 2000×1400 dp（渲染 4000×2800 像素，原来 2160×1280），打开就是宽的，不用每次手动拉窗口右下角
- **默认档位定为「特大」**：新装或清数据后打开就是大字，省一步

### 5.0（versionCode 50）

- **界面字号四档可调**：小 / 标准 / 大 / 特大（1.0 / 1.3 / 1.7 / 2.1 倍），标题行右边点一下就变，重启后还记得。字放大是同时放大 dp 和 sp，所以字占的真实像素变多——在头显里更清楚，**截屏和录屏里的字也不再糊**
- **窗口改为固定尺寸**（`WorldScale.Fixed`）：走近面板是真的变大，不再像以前那样一靠近就被系统缩小、越近越糊

### 4.9（versionCode 49）

- 新增**新建文件夹**：选电脑保存位置时可以当场建目录；「文件管理」里也能建、能重命名、能移动
- 能连 **NAS / 网盘**：WebDAV（坚果云、群晖、极空间、Alist）、局域网 NAS（SMB）、FTP、SFTP
- **拍完即传**：截图 / 录屏一保存就自动上传到勾选的那台电脑或那个网络存储，不用再点发送；每台电脑各记各的目录；不在同一局域网时排队，回来补传
- 局域网互传、头显本地文件管理、旧版电脑端兼容提示

### 4.8 及更早

- 局域网自动发现电脑端（UDP 8898）+ 双向互传（HTTP 8899）、全盘文件选择器与缩略图

## 截图

| 电脑端 | 空间面板 |
| --- | --- |
| ![电脑端](docs/screenshots/pc-app.png) | ![文件管理](docs/screenshots/spatial-window.jpg) |
