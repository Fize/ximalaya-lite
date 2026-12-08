# 音效功能（内置效果包 + 客户端会员判定）· 结论与实现

> 面向实现与维护的定稿文档。只保留结论、原理与验证数据；推导过程与已证伪的假设不再保留。
> 相关：`progress.md`（整体路线图）、`libencrypt-natives.md`（libencrypt 的 47 个 native 参考表）。

---

## 1. 结论

音效（清澈人声/音量均衡/智能降噪等）由**本地 DSP 引擎 + APK 内置的效果包**共同构成：

- **引擎**：`libhisound.so` + `libijkffmpeg.so`，通过 `Pipeline` 处理 PCM
- **效果包**：`effect.json` 描述 DSP 模块图（EQ/压缩/降噪/混响…），算法在 so 里
- **权限**：7 个包全部内置，面板直接列出；仅 `清澈人声` 免费，其余 6 个按账号会员状态在客户端置灰

效果包随 APK 内置，不做在线下载 —— 取包所需的 `play_url_key` 在本项目内不可得（原因见第 5 节），
也没有替代来源。因为包都已在本地，音效列表不再调用服务端的 `qualityAndEffect` 接口（第 2 节仅作官方行为存档）。

> 变更（本次改动）：原先“面板 = 服务端下发 ∩ 内置”的做法已废除。实测该接口只返回 `1/2/3`
> （清澈人声、超重低音、剧院混响），其中两个会员包并未内置，导致面板只剩一项；其余 6 个内置包
> 从未被下发。现改为固定列出 7 个内置包，会员校验在客户端完成。

---

## 2. 原版行为（已验证的机制，仅存档）

> 本节记录官方接口的事实，供以后查证；本项目当前**不调用**这些接口。

### 2.1 接口

```
GET https://mobile.ximalaya.com/mobile-playpage/playpage/track/qualityAndEffect/{trackId}/ts-{毫秒}
    ?albumId={albumId}&device=android[&effectSdkVersion=…][&canPlaySound=…][&canPlayDolby=…]
Headers: user-agent: ting_9.4.74.3(Android) | Accept: */* | Cookie2: $version=1 | Cookie: …
```

必要条件（缺一即 `ret:-1`）：路径带 `/ts-{毫秒}`、查询带 `device=android`、头带 `Cookie2: $version=1`。

响应 `data.soundEffectInfo`：

```jsonc
{ "soundEffects": [ { "id":2, "name":"清澈人声", "desc":"…", "isNeedVip":false, "isAuthorized":true,
                      "downloadUrl":"<密文>", "md5":"…", "effectVersion":5, "canLowDevice":true } ],
  "version":…, "sampleTimes":6, "vipGuide":{…}, "encryptVersion":1 }
```

- `effectSdkVersion` 被服务端**严格校验**：只接受已知值（实测 `0.7.8` 通过，其余报错）；不带该参数也可正常返回。
- **Cookie 的身份前缀与 token 必须成对**：只发 `1&_device=…&<版本>;` 而不带 `1&_token=…;` 时，
  服务端把调用方当成"已登出的账号"，**把所有音效都标成 `isNeedVip=true, isAuthorized=false`**
  （免费项 清澈人声 也会被降级）。未登录时只发 `channel=…;impl=…;osversion=…;` 即可。
- 匿名与登录态返回不同：匿名只有免费项可用；登录后按账号下发并给出 `isAuthorized`。

### 2.2 权限与状态

```
可用 = !isNeedVip || isAuthorized || (isNeedVip && 会员)
```

引擎状态机：`0` 关闭 / `100` 试听中 / `150` 正式生效。

### 2.3 包与引擎

| 环节 | 规则 |
|---|---|
| 目录 | `filesDir/sound_effect/un_zip_se_{id}__{effectVersion}/{包名}/effect.json` |
| 完整性 | 服务端给 `md5` 时校验 |
| 版本门禁 | `effect.json` 的 `min_sdk_version`/`max_sdk_version` 对比 `Version.getVersion()`（本包为 `0.7.0~0.8.0`，引擎 0.7.8） |
| 引擎初始化 | `init(workPath, createEffectsConfig(false) + 注入音频格式)` → `reinitModule(workPath, 包JSON)` → `play()` |
| 处理 | `pushPcm(buffers, 字节偏移, 帧数, 时间戳, eos)` / `pullPcm(...)` |
| 格式注入 | 把 `channel_layout`/`sample_format`/`sample_rate` 写进模板的 `modules.source`、`modules.sink` |

官方把引擎放在播放进程，加解密库在另一进程；本项目沿用同样的隔离：
`libhisound`/`libijkffmpeg` 在主进程（播放侧），`libencrypt` 只在 `:historySigner` 进程。

---

## 3. 本项目的实现

| 文件 | 职责 |
|---|---|
| `com/ximalaya/audalgs/hisound/*` | 引擎桥接。**`Pipeline` 必须保留 `long mNativePipeline` 字段名**，方法名固定为 `native_*`；`HiSoundException(int,String)` 等异常构造签名不可改；加载顺序 `ijkffmpeg` → `hisound` |
| `jniLibs/arm64-v8a/libhisound.so`、`libijkffmpeg.so` | 引擎（4KB 页对齐） |
| `assets/effects/{id}/{包名}/…` | 内置 7 个包 |
| `EffectPackStore` | 首启释放 assets 到官方目录布局；页大小能力检测 |
| `SoundEffectProcessor` | media3 `BaseAudioProcessor` 移植；空输入、引擎无输出/全 0 时回退 dry PCM，并上报「未生效」，见 3.3 |
| `SoundEffectRenderersFactory` | 覆写 `buildAudioSink` → `DefaultAudioSink.Builder.setAudioProcessors` |
| `SoundEffects` | 服务与 UI 共享的选择句柄 + 持久化 |
| `SoundEffectPanel` | 面板：固定列出 7 个内置包，会员包按账号会员状态置灰 |

### 3.1 AudioProcessor 契约映射（ExoPlayer2 → media3）

| 原版 | media3 |
|---|---|
| `audio.j`（BaseAudioProcessor） | `androidx.media3.common.audio.BaseAudioProcessor` |
| `b(a.a)` | `onConfigure(AudioFormat)` |
| `h()` / `i()` / `j()` | `onQueueEndOfStream()` / `onFlush()` / `onReset()` |
| `c()` | `getOutput()` |
| `a(ByteBuffer)` | `queueInput` 由子类实现，用 `replaceOutputBuffer(n)` 换缓冲 |
| 无对应 | media3 无 `onRelease`，释放逻辑放 `onReset()` |

### 3.2 内置包清单（共 7 个，原始 2.18 MB）

| id | 名称 | 会员 | 说明 |
|---|---|---|---|
| 2 | 清澈人声 | 免费 | 人声增强（EQ + 压缩 + 去齿音 + 限制） |
| 4 | 音量均衡 | 需会员 | AGC |
| 12 | 高频修复 | 需会员 | 带宽扩展 |
| 15 | 快节奏 | 需会员 | VAD 跳静音 |
| 7 | 恐怖悬疑 | 需会员 | 混响 + 立体声展宽 |
| 5 | 智能降噪 | 需会员 | DeepFilterNet（含模型） |
| 10 | 人声独享 | 需会员 | DeepFilterNet 人声分离（含模型） |

其余官方包（助眠音效、音乐厅/咖啡馆/图书馆环境音、黑胶/磁带模拟等）体积大且多为音频素材，
未内置；如需可后续做「用户导入」。

### 3.3 失效回退与「未生效」标记

- 未选音效：逐字节透传，不进入引擎。
- 选了音效但引擎初始化失败，或该 buffer 没有输出，或输出全 0 且引擎自本次选择以来从未产出非零帧：
  用 dry copy 回退原始 PCM，保证不会静音。
- 输出与输入逐字节相同（例如 `#12` 在 44.1k 立体声下）→ 不替换（本来就是原始音频），但标记为未生效。
- 连续 8 个回退 buffer 才置位 `SoundEffects.notApplied`，连续 8 个有效 buffer 才清除，避免瞬态抖动。
- AudioSink 强制 `setEnableFloatOutput(false)`：hiSound 只接受整数 PCM；float 会把 32-bit 样本
  误标成 `f16`，导致所有效果包初始化失败并一起回退。
- **release 构建必须保留 JNI 绑定**：`proguard-rules.pro` 需要
  `-keep class com.ximalaya.audalgs.hisound.** { *; }`。libhisound 的 `JNI_OnLoad` 按精确名字查找
  `Pipeline` 的 native 方法与 `mNativePipeline` 字段；被 R8 改名/裁剪后返回 `JNI_ERR`，所有包
  初始化失败。debug 不复现，必须用 release 包验证音效。
- UI：播放器按钮显示「音效·未生效」，面板顶部按原因提示：
  「音效引擎初始化失败，已回退原始音频」/「该音效没有输出，已回退原始音频」/
  「该音效对当前节目没有产生变化，保留原始音频」；选中项追加「（未生效）」。

---

## 4. 已验证（4KB / API 34 模拟器）

```
engineSupported=true               version=0.7.8       bundled=[2,4,5,7,10,12,15]
empty input output=0               passthrough identical=true
agc tone lastFallback=true identical=true notApplied=true
select(2)=true hasEffect=true      select(null)=true hasEffect=false
持久化: shared_prefs/sound-effects.xml → selected-id=2
真实播放(广播): /proc/<pid>/maps 含 libhisound.so, libijkffmpeg.so
               hisound: "filter_graph.limiter"/"resampler2"/"output_loudness"/"sink" → Playing
               audio_flinger: MIXER, Standby: no, 48000 Hz；无错误日志
```

全包矩阵（`EffectPacksVerification`；diff = 逐样本平均绝对差，>1 视为生效）：

| id | 44.1k/2ch 合成 | 48k/1ch 合成 | 44.1k/2ch 语音 | 结论 |
|---|---|---|---|---|
| 2 清澈人声 | APPLIED 5473 | APPLIED 5782 | APPLIED 4484 | 生效 |
| 4 音量均衡 | 回退 dry（AGC 对非语音不出帧） | 回退 dry | APPLIED 2217 | 只在语音上工作 |
| 5 智能降噪 | APPLIED 3574 | APPLIED 5388 | APPLIED 2892 | 生效 |
| 7 恐怖悬疑 | APPLIED 5470 | APPLIED 4168 | APPLIED 3860 | 生效 |
| 10 人声独享 | APPLIED 4297（纯音接近静音） | APPLIED 4400 | APPLIED 2892 | 生效 |
| 12 高频修复 | 直通（diff 0） | 轻微 248 | 直通（diff 0） | HiBWE 面向 14k 输入，44.1k 立体声无变化 |
| 15 快节奏 | APPLIED 7915 | APPLIED 4733 | APPLIED 3507 | 时间伸缩，输出变长 |

切换 `2 → 4 → 7 → 2 → 15` 均能重建引擎；选「关闭」后输出与输入逐字节一致。

---

## 5. 为什么不用 `play_url_key`（原理）

`af.b(密文)` = `dqiqRQFpQn(ctx, hexToBytes(CduekLxHQQ(ctx,"play_url_key")), Base64URL(密文))`。

`CduekLxHQQ` 在**任何**调用方环境下对本项目都返回 `null`。已确认的性质：

1. **纯内存计算**：`strace` 观测其调用窗口内无文件读取、无 PackageManager（binder）调用、无网络。
2. **库内无键名表**：运行内存中既无 `play_url_key` 等字面量，也无其 MD5。
3. **不来自持久化数据**：把官方 App 的整个 `/data/data` 复制到同包名构建，仍为 `null`。
4. **不是初始化/进程/页大小/包名问题**：均已实测排除。

⇒ 该密钥由「进程内身份属性 + 库内秘密」派生，其中身份属性含无法一致的项（签名/安装路径）。
复现它等于复原厂商的密钥保护机制，不在本项目范围内。

**代价**：新音效需发版（或后续做用户导入），不存在"在线自动更新效果包"这条路。

---

## 6. 已知限制与待办

| 项 | 状态 |
|---|---|
| 16KB 页设备 | `libhisound`/`libijkffmpeg` 为 4KB 对齐，linker 直接拒绝加载。`EffectPackStore.engineSupported()` 已按 `sysconf(_SC_PAGESIZE)==4096` 判定并隐藏入口；16KB 实机分支未跑 |
| 试听态（`100`） | 未实现，当前只有开/关 |
| 用户导入大包 | 未实现 |
| 尾帧 | `queueInput` 每次少约 2KB（未 drain 尾部），听感无影响 |
| 内置包与权限 | 面板固定列出 7 个内置包；会员包在打开面板时按需读取账号会员状态（`MembershipApi`，结果缓存在内存），未确认或非会员时置灰。只有确定拿到“非会员”结果才清除已选的会员音效；查询失败只置灰，不清除选择 |
