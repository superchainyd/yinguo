# 音果

车机大屏上的红果短剧 + 抖音第三方客户端。安卓 9 起，仅 arm64。

> 非官方项目，与抖音、红果及其权利方无关。平台商标与内容归各权利人所有。
> 仅供学习交流，请勿商用，请遵守平台条款和当地法律。
> 接口都是非官方的，可能随时失效，登录账号也有被风控的风险。行车时驾驶员请勿观看。

## 版式

- 横的窗口（全屏、2/3）用大屏版式：视频铺满，点画面出浮层，4 秒不碰收起。
- 竖的窗口（1/3）用手机抖音版式：首页就是推荐流，点画面暂停。
- 只有深色一套配色；画面填不满的地方留纯黑。
- 换集/换条：上下滑、浮层按钮、方向盘上一首/下一首（走系统媒体会话）。

## 结构

- `app/`：Compose 界面。`ui/Stage.kt` 是两个平台共用的播放台，`ui/Look.kt` 的 `Frame` 决定版式和缩放。
- `native/rust-core`：抖音接口与签名；`native/hg-bridge`：红果接口与解密代理。两者在应用进程内监听回环地址。
- `native/hevc`：自带的 H.265 软件解码（FFmpeg），给系统里没有 H.265 的车机用（如部分 8295），视频和 HEIC 封面共用；系统能解时不启用。
- 列表接在旧内容后面而不是替换，免得正要点的卡片被换掉。
- 发给回环地址的请求不走系统代理（`CoreClient.LoopbackDirect`），车机设了代理也能用。

## 构建

```bash
tools/build-native.sh        # 首次必跑，之后改了 native/ 才需要；要 Rust、Go、NDK 28.2，会从官网下载 FFmpeg 源码
./gradlew :app:assembleRelease
```

正式签名读 `~/.config/kankan-duanju/signing.properties`，没有就用本机调试证书。

## 来源与许可

抖音核心、红果桥接和 JNI 类来自
[MyDouyin-Android-Tablet](https://github.com/catmint163/MyDouyin-Android-Tablet)、
[MyDouyin-Android](https://github.com/065021/MyDouyin-Android) 和
[MyDouyin](https://github.com/margbug01/MyDouyin)，红果接口用
[openhongguo](https://github.com/beilunyang/openhongguo)。具体文件和改动见 [NOTICE](NOTICE)。

本项目以 [Apache-2.0](LICENSE) 发布。
