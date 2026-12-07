# libencrypt.so · JNI 注册表（运行时读取，47 项）

在自家 App 内加载 `libencrypt.so`（与官方 SHA256 一致：`06bb61e6…`）后，
从 `/proc/self/maps` 取基址，再读 `RegisterNatives` 表（RVA `0x9a0e0`）。
这样避开了手工解混淆（表在加载时由 `.datadiv_decode` 解密到内存）。

| # | Java 方法 | 签名 | RVA |
|---|---|---|---|
| 0 | xKWKHbbjRy | Context,[String,[String,I,Z→String | 0x17100 |
| 1 | hqpYzLYWds | 同上 | 0x174f4 |
| 2 | WDfiUGBkMs | 同上 | 0x176e8 |
| 3 | DBlPuHwuEE | 同上 | 0x17a04 |
| 4 | BAOResUOvR | 同上 | 0x17b40 |
| 5 | krYmrcAbvA | 同上 | 0x17c70 |
| 6 | veMzORjVkF | Context,Map→String | 0x17dac |
| 7 | sfDEESzQXQ | Context,[String,[String,I→String | 0x198b0 |
| 8 | RULEjjKQFe | Context,String→String | 0x199dc |
| 9 | ePGYFRhCLv | Context,[B→[B | 0x1a244 |
| 10 | nNpJXBTUnk | Context,String→String | 0x1a370 |
| 11 | bXSFeCyFMU | Context,[B→[B | 0x1a9ac |
| 12 | jBCUXLhdiT | Context,String→String | 0x1ae44 |
| 13 | lTunxMTWnc | Context,String→String | 0x1b73c |
| 14 | RxTkyDoELD | Context,String→String | 0x1c058 |
| 15 | iEswPoAjDC | Context,String→String | 0x1c190 |
| 16 | xLySFQmJLz | Context,String→String | 0x1c2c8 |
| 17 | GEEemZwMvC | Context,String→String | 0x1c3f4 |
| 18 | mjeDkmLiUZ | Context,[B→[B | 0x1c530 |
| 19 | pmTQGJMvJa | Context→String（设备 id） | 0x1c8c8 |
| 20 | OORARNmSWI | Context,Z,Z→String（设备 token） | 0x1cae0 |
| 21 | yfuctYlsUF | Context→String | 0x1cfc0 |
| 22 | UqxRtnIrcr | Context,I→List（枚举安装包） | 0x1f120 |
| 23 | KDBRBOeaVI | Context,String,Z→String | 0x1f460 |
| 24 | lsGbiddNcK | Context,[B→[B | 0x205fc |
| 25 | QByWzxMNka | Context,String→String | 0x20a04 |
| 26 | ihIEOhwumL | Context→I | 0x217d8 |
| 27 | TMHzidqCMk | Context,String→String | 0x21a94 |
| 28 | NHOJFaNeVY | Context,String→String | 0x21fbc |
| 29 | QnlwMbydoS | Context,String→String | 0x22810 |
| 30 | OJljmYtuod | Context→J | 0x22fc0 |
| 31 | PmlEZSuoIa | Context,J,[B,I→[B | 0x23164 |
| 32 | cdQCQXVFDT | Context,J,[B,I→[B | 0x234ec |
| 33 | JJiCCmabYm | Context,J→V | 0x23b1c |
| 34 | **CduekLxHQQ** | **Context,String→String（资源密钥）** | **0x23c94** |
| 35 | UNZIWbHFBV | Context,String,String→String | 0x258a4 |
| 36 | MskrWrSJQZ | Context,[B,[B→[B | 0x25ac8 |
| 37 | uYNwhHAoVJ | Context,[B,[B→[B | 0x25d28 |
| 38 | RkTYvhdOeo | Context,[B,[B,[B→[B | 0x25e98 |
| 39 | uqdMsgeZQB | Context,[B,[B→[B | 0x25f80 |
| 40 | dqiqRQFpQn | Context,[B,[B→[B（对称解密） | 0x261e0 |
| 41 | cYWOoJESuO | Context,String→String（V2 解密） | 0x263e0 |
| 42 | IpXobGzBdC | Context,[B,[B→[B | 0x264f0 |
| 43 | iwYUxeHLMo | Context→String | 0x266a4 |
| 44 | HWwPmjpYCb | Context,String→String | 0x26764 |
| 45 | JPXkkYluOD | Context,Z,String→String | 0x26914 |
| 46 | rsKTJLgiZD | Context→String | 0x27b24 |

## `CduekLxHQQ`（资源密钥）的定性结论

调用链：`af.b(密文)` = `dqiqRQFpQn(ctx, hexToBytes(CduekLxHQQ(ctx,"play_url_key")), Base64URL(密文))`。

在本项目内 `CduekLxHQQ` 恒为 `null`。已确认的性质：

| # | 性质 | 依据 |
|---|---|---|
| 1 | 纯内存计算：调用窗口内无文件读取、无 binder（PackageManager）调用、无网络 | `strace -tt -f` 精确对齐调用时刻 |
| 2 | 库内既无键名明文，也无 `md5(键名)` 索引 | 读取该库全部映射做内存搜索，0 命中 |
| 3 | 不来自持久化数据 | 把官方 App 的整个 `/data/data` 复制到同包名构建，仍 `null` |
| 4 | 非初始化 / 进程隔离 / 页大小 / 包名所致 | 逐项实测排除 |
| 5 | 入口处的全局量判断是不透明谓词 | 该全局在官方进程里同样为 0，且库内无其他写入点 |

⇒ 密钥由「进程内身份属性 + 库内秘密」派生，其中身份属性含无法一致的项（签名 / APK 安装路径）。
复现它等价于复原厂商的密钥保护机制，超出本项目范围（详见 `sound-effects.md` 第 5 节）。

## 附带发现

- 47 个 native 全部有静态/运行时定位，可用于后续分析（例如判断某能力是否需要 Java 回调）。
- 早期调用崩溃均因**缺少 Java 回调类**（`BaseDeviceUtil`、`DeviceTokenUtil`），补齐后设备身份族
  （`OORARNmSWI` 设备 token、`pmTQGJMvJa` 设备 id）可正常返回。这与密钥无关，但说明该库确实会回调宿主 App。
- `BaseDeviceUtil.checkSignature` 只在调试态抛异常，release 下为空操作。
