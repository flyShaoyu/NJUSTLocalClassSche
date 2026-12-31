<p align="center">
  <img src="android/app/src/main/res/drawable/app_icon.png" width="88" alt="周三课表应用图标">
</p>

<h1 align="center">（伪）周三课表 · ClassSche</h1>

<p align="center">南京理工大学 Android 课表 · 同步后，离线也能查课表、考试和成绩。</p>

<p align="center">
  <a href="https://gitee.com/flyshaoyu/njust_localclasssche/releases"><strong>从 Gitee 下载</strong></a> ·
  <a href="https://github.com/flyShaoyu/NJUSTLocalClassSche/releases/latest"><strong>从 GitHub 下载</strong></a> ·
  <a href="https://github.com/flyShaoyu/NJUSTLocalClassSche/issues">反馈问题</a>
</p>

支持 **Android 8.0 及以上**。这是面向南理工同学的非官方应用，界面参考了「周三课表」。首次登录、更新数据和使用在线服务需要联网。

## 界面一览

| [课表查询](docs/images/timetable.png) | [考试安排](docs/images/exam.png) | [成绩查询](docs/images/score.png) |
| :---: | :---: | :---: |
| ![周课表按星期和节次排列，课程块显示时间和教室](docs/images/timetable.png) | ![展开最近一场考试，查看考场、座位号和剩余天数](docs/images/exam.png) | ![成绩页展示学分、加权平均分、GPA 和课程明细](docs/images/score.png) |

*点击标题可查看大图。*

### 首页 · 最近事件

打开首页就能看到最近的课程和考试。新成绩发布后，点「成绩更新」可直接查看高亮的变动项。想在出门前刷新一次，点「更新数据」即可。

- **课表查询**　左右滑动切换周次，点右上角换学期。点课程块查看老师、教室、周次和学分。同一时段有多门课时，可以在详情里切换查看。
- **添加日程**　把社团活动、自习或实验安排加到课表里。可以选多周、自定起止时间，跨课间也可以。地点和备注选填，日程只保存在本机。
- **考试安排**　默认展开最近一场尚未结束的考试，方便找考场和座位号。周课表里也能看到考试，切到全学期视图则隐藏考试。

### 成绩 · 这学期修了多少学分？

在「成绩查询」按学期查看课程，勾选想统计的科目，就能看到对应的总学分、加权平均分和 GPA。四六级等考试记录可从首页「等级考试」查看。

点「通识选修学分统计」查看各类别已通过的学分。遇到未收录、分类有冲突或需要标为辅修的课程，进入编辑模式，长按课程或拖动右侧三条横线重新分类，再点保存。分类调整仅在本机生效，学分认定以学校为准。

### 校园服务 · 找教室、查书、收邮件

| 想做什么 | 从哪里进入 | 可以怎么用 |
| --- | --- | --- |
| 找自习室 | 小工具 → 空闲教室 | 选教学楼、日期和多个时段，只看这些时段都空闲的教室 |
| 查一门课 | 小工具 → 课程搜索 | 按课程名或老师查上课安排，也能进入教师课表 |
| 选课和预览课表 | 小工具 → 选课 / 抢课 | 按学分、星期、实际节次和周次筛选，同类多选时优先显示符合更多条件的课程。目录星标会同步到通识选课的同名课程，在线也能单独收藏教学班。右上角可离线预览上次读取的已选课表。手动选退课需在应用内确认 |
| 关注课程余量 | 选课 / 抢课 → 抢课 → 加提醒 | 选好时段和教学班后，余量或排课变化会发通知。提醒不会自动提交。默认每 12～18 分钟检查一次，系统省电或断网可能推迟 |
| 自动选课和换课（开发版） | 选课 / 抢课 → 抢课 | 可设置三组列表，分别选择北京时间段、备选班和要退的原课。每组按优先级只选第一门符合条件的课，不指定原课就直接选入。**换课要先退再选，可能丢失原课且无法选入新课。** 遇到额外选项或结果不明时任务会暂停，请先核对教务已选列表 |
| 完成评教 | 小工具 → 课程评教 | 设置评级和评语，逐门预览，确认后会向教务系统正式提交 |
| 连校园网 | 小工具 → 网络登录 | 先连校园 Wi-Fi，再在应用内认证。此页面只走 Wi-Fi |
| 找书 | 图书搜索 | 查馆藏、收藏图书。用图书馆账号单独登录「我的图书馆」可查看超期和到书信息 |
| 收发校邮 | 邮件管理 | 按页内引导开启 IMAP/SMTP，用完整邮箱地址和客户端专用密码登录。支持写信、回复和新邮件提醒，附件仅显示名称 |
| 打开学校网站 | 常用网站 | 打开教务、校园服务和考试网站，也可以复制链接 |

## 首次使用

1. 在 [Gitee](https://gitee.com/flyshaoyu/njust_localclasssche/releases) 或 [GitHub](https://github.com/flyShaoyu/NJUSTLocalClassSche/releases/latest) 的正式版附件中下载并安装 **`classsche-版本号.apk`**。`manifest.json` 和 `classsche-assets.zip` 由应用处理，无需手动下载。
2. 打开 **我的 → 登录**，填写学号和**智慧理工服务门户密码**，点「提交登录」。也可以选择「微信扫码登录」，扫码后在微信确认。学校要求图形验证码时，按页面提示手动填写。
3. 同步完成后，在 **首页 → 课表查询** 核对学期和周次。若要接收上课和考试提醒，请允许系统通知，在 **我的 → 通知设置** 调整提前量。

## 同步、提醒与常见问题

**为什么切回应用后没有刷新成绩？**

默认情况下，应用重新启动时会检查一次成绩和考试安排。从后台切回来不会重复检查。定时检查默认每 2 小时一次，可在「我的 → 后台同步设置」改间隔、限制为仅 Wi-Fi 或关闭。邮件单独在「我的 → 邮件更新与通知」设置，系统省电策略可能延迟提醒。

**教务网很慢，更新失败怎么办？**

先查看上次同步的缓存，稍后再点「更新数据」。如果学校要求验证码或拒绝认证，自动登录会暂停，请到「我的 → 登录」手动完成验证。考试时间、地点和座位如有疑问，请以教务系统为准。

**怎么升级？**

打开「我的 → 检查更新」。检查结果会缓存 24 小时，想立即再查一次可点「重新获取更新」。下载时可以切到后台，点下载弹窗的 × 会取消并清理未完成的安装包。

**数据存在哪里？**

教务缓存、自建日程和分类更正保存在手机上。应用使用 Android Keystore 保护保存的教务密码、图书馆密码和邮箱客户端专用密码。卸载或清除应用数据前，请留意本地日程和分类更正会一并丢失。

遇到问题可[提交 Issue](https://github.com/flyShaoyu/NJUSTLocalClassSche/issues)，附上应用版本、Android 版本、操作步骤和错误提示。「我的 → 日志」可帮助定位问题。请先遮住姓名、学号、邮箱、密码、验证码、二维码、Cookie 和登录票据。

---

## 开发与构建

手机用户安装 APK 即可。下面的步骤供需要修改代码、构建安装包或在电脑上导出教务数据的开发者使用。

### 本地构建 Android

准备 Node.js 20+、npm、JDK 17 和 Android SDK 35。以下 PowerShell 命令从仓库根目录执行。只构建空数据模板时，无需配置教务账号。

```powershell
npm ci
npm run export:android
Set-Location android
.\gradlew.bat :app:assembleDebug
Set-Location ..
```

输出位于 `android/app/build/outputs/apk/debug/app-debug.apk`。若要包含首页图集，先按下节生成本地数据，再依次运行 `npm run render:ui`、`npm run export:android` 和 Gradle 构建。导出步骤会读取渲染生成的首页图片清单，请勿并行执行。

### 桌面端抓取与调试

安装好 npm 依赖后，安装 Chromium 并创建本地配置。已有 `.env` 时保留原文件。

```powershell
npx playwright install chromium
if (-not (Test-Path .env)) { Copy-Item .env.example .env }
```

在 `.env` 中按需填写 `USERNAME`（学号）、`PASSWORD`（智慧理工服务门户密码）和 `SEMESTER`（可选的考试查询学期）。留空密码时可在浏览器内手动登录。执行 `npm run start` 后，原始网页、JSON、预览页面和浏览器登录状态保存在 `artifacts/`。

| 命令 | 用途 |
| --- | --- |
| `npm run fetch:exams`、`npm run fetch:scores`、`npm run fetch:level-exams` | 分别更新考试安排、成绩和等级考试 |
| `npm run fetch:general-education` | 读取校方通识分类表，也可通过 `--file` 导入已保存的网页 |
| `npm run parse` | 重新解析已保存的网页 |
| `npm run render:ui` | 用已有 JSON 生成本地页面，至少需要 `artifacts/timetable.json` |
| `npm run verify:home` | 验证首页相关数据流程，范围见 [API.md](API.md) |
| `npm run check` | TypeScript 类型检查 |
| `npm run build` 后运行 `node --test tests/*.test.mjs` | 编译并运行回归测试，部分用例依赖已构建的 Android 工程 |

请勿提交 `.env`、`artifacts/`、登录状态、签名文件或 APK。

### 源码与文档

- [项目文件索引](FILE-INDEX.md) 按功能定位代码。[桌面端](src/README.md) 负责抓取、解析和页面渲染，[Android 端](ANDROID.md) 负责登录、缓存、通知和后台同步。
- [接口说明](API.md) · [学校页面验证记录](FEATURE-AUDIT.md) · [登录迁移记录](LOGIN-MIGRATION.md)
- [协作约定](AGENT.md) · [提示词记录](PROMPTS.md) · [Apache 2.0 许可证](LICENSE)

本项目主要由 Codex 生成和维护，欢迎提交 Issue 和 Pull Request。

<details>
<summary>作者推荐的其他项目</summary>

- [chaoxing](https://github.com/Samueli924/chaoxing)
- [ChaoxingSignFaker](https://github.com/aquamarine5/ChaoxingSignFaker)
- [fuckZHS](https://github.com/VermiIIi0n/fuckZHS)

</details>
