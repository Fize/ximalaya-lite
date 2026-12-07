# 功能对齐原版 · 路线图与现状

> 目标：按原版喜马拉雅 App 的实际能力复刻播放设置、音效与直播/电台内容。
> 能否使用由**账号的服务端权限字段**决定，客户端不自行放行、也不绕过。
> 方法：以官方正式版 APK 的静态分析为主，辅以匿名/登录态接口实测与模拟器验证。

| 文档 | 内容 |
|---|---|
| 本文 | 路线图、各阶段状态、环境与结论速览 |
| `sound-effects.md` | 音效功能的结论与实现（含已验证数据、限制） |
| `libencrypt-natives.md` | libencrypt 的 47 个 native 参考表与密钥结论 |

---

## 1. 阶段与状态

| 阶段 | 内容 | 状态 |
|---|---|---|
| — | 直播/电台播放 UI 修复 | ✅ 已提交 `f3a2275` |
| 阶段 1 | 本地播放设置：音量增强、与其他应用同时播放、睡眠 0.8× 倍速 | ⬜ 未开始（无外部依赖，可独立推进） |
| 阶段 2 | 服务端音效接入 | ✅ **已实现**（内置效果包方案，见 `sound-effects.md`） |
| 阶段 3 | 抓包补齐剩余接口：直播间列表、音质接口、按分类列电台 | ⬜ 未开始 |

---

## 2. 原版设置项清单（静态分析结论）

| 功能 | 原版做法 | 本项目 |
|---|---|---|
| 音效 | 服务端下发效果包 + 本地 DSP 引擎，`isNeedVip`/`isAuthorized` 放行 | ✅ 已实现（内置包） |
| 音量增强 | 音量到顶后继续按音量键弹 100%–400%，`LoudnessEnhancer` 增益；耳机接入不弹 | 可本地实现（阶段 1） |
| 与其他应用同时播放 | 播放设置开关 + 确认弹窗，对应偏好 `play_continue_when_interrupted` | 可本地实现（阶段 1） |
| 睡眠模式 | 0.8× + 背景音去除（走效果包）+ 白噪音 | 倍速部分可本地做 |
| 锁屏歌词 | 播放设置开关 | 本项目无歌词数据源，暂不具备前提 |
| 音质（流畅/标准/高清/超高/无损/全景声） | 分 Wi-Fi/非 Wi-Fi 设档，高档需会员 | 接口待验证（阶段 3） |

---

## 3. 直播 / 电台接口（匿名可用性）

| 接口 | 结论 |
|---|---|
| `live.ximalaya.com/radio-first-page-app/homePage` | ✅ 可用（现有实现） |
| `…/homePage/v2` | ✅ 可用，**条数更多**（头部调频 15、找电台 24，分类字段更丰富）→ 建议切换 |
| `…/radio/getChangeRadioList` | ✅ 可用（换一批） |
| `live-web/v2/radio/category` | ❌ 内部错误；按分类列电台的真实接口未找到 |
| 直播间列表（分类/热门） | ❌ 未定位（反编译中路径为拼接，静态搜不到）→ 需抓包 |
| `mobile-playpage/…/track/quality` | ❌ 匿名 `ret:-1`；`qualityAndEffect` 已在音效实现中打通，可直接复用其请求形态 |
| `…/track/qualityAndEffect` | ✅ 已验证（见 `sound-effects.md`） |

---

## 4. 关键结论

1. **音效可完整复刻**，但"在线自动更新效果包"不可得：`play_url_key` 由「进程内身份属性 + 库内秘密」
   派生，无法在不复原厂商密钥保护的前提下取得（`sound-effects.md` 第 5 节）。
2. **引擎覆盖面的硬约束**：`libhisound`/`libijkffmpeg` 为 4KB 页对齐，16KB 页设备（Android 15+ 新机）
   linker 直接拒绝加载 —— 与密钥无关，无法绕过，只能按能力降级。
3. **官方进程模型**：引擎在播放进程、加密库在另一进程；本项目沿用同样隔离
   （`libhisound` 在主进程，`libencrypt` 仅在 `:historySigner`）。

---

## 5. 环境记录

| 项 | 说明 |
|---|---|
| 官方 APK | `9.4.74.3`（`com.ximalaya.ting.android`，targetSdk 30，仅 arm64-v8a） |
| 反编译产物 | jadx，约 46671 个 `.java`（静态分析的来源） |
| 4KB AVD | `Xmly4K`（`system-images;android-34;google_apis;arm64-v8a`），`adb root` 可用；4KB 页是引擎可用的前提 |
| 16KB AVD | `Pixel_10_Pro`（`android-37.2/google_apis_playstore_ps16k`），用于验证降级路径 |
| 效果包底稿 | `~/xmly-effectpacks/`（官方客户端实际下载产物，23 个包，md5 与接口一致） |
| cmdline-tools | `~/Library/Android/sdk/cmdline-tools/latest`（用于建 AVD） |
