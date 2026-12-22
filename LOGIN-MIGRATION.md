# 统一认证与教务入口迁移记录

本记录描述 2026-09-29 的本地验证和当前实现。它不是学校网站的长期可用性保证；入口变化时应重新检查。

## 当前入口与凭据

- 统一认证：`https://ids.njust.edu.cn/authserver/login?service=https%3A%2F%2Fehall2.njust.edu.cn%2Flogin`
- 教务 SSO：`https://bkjw.njust.edu.cn/njlgdx/indexsso.jsp`
- 课表直达：`https://bkjw.njust.edu.cn/njlgdx/xskb/xskb_list.do`
- `.env` 中使用 `USERNAME` 和单一的 `PASSWORD`；`PASSWORD` 是**智慧理工服务门户密码**。不要在文档、日志或提交中保存实际值。

只登录门户不等于已登录教务。访问教务 SSO 后，校方会为教务域名建立会话。旧 IP 的 Cookie 不能直接改域名迁移；桌面端继续用 Playwright `storageState.json` 复用登录态，Android 端继续用 WebView `CookieManager`。两端不直接共享 Cookie 文件。

## 2026-09-29 页面检查

课表 URL 有时会返回 HTTP 200 的旧登录表单，地址仍是课表路径。代码因此同时检查登录表单、跳转目标和 `#kbtable` 等业务内容；缺少有效表格时不能覆盖原缓存。考试、成绩、等级考试同样检查页面结构。Android 纯 HTTP 登录需按 CAS 表单要求提交，额外验证由用户在认证网页完成。

当时完整桌面抓取、保存后复用登录态、五类生成页面加载和 Android APK 构建通过。没有连接手机或模拟器，因此 WebView 交互、验证码和后台定时任务未做设备端端到端验证。实际密码、完整 Cookie 与临时票据均未写入本记录；调试文件位于被 Git 忽略的 `artifacts/`。

## 2026-11-15 SSO 循环跳转修复

用户日志显示 IDS 与教务 `indexsso.jsp` 多轮 HTTP 302，未到密码提交步骤。对无账号、无 Cookie 的教务 SSO 入口进行只读检查，当前 IDS `service` 参数指向 `http://bkjw.njust.edu.cn/njlgdx/indexsso.jsp`；旧 HTTP 客户端会把回调强制改成 HTTPS。CAS 校验要求与发票据时的 service 匹配，因此协议改写可能导致教务拒绝票据后再次请求认证。

`HeadlessLoginClient` 现在从可信 HTTPS IDS 登录地址读取并核验该固定 service，仅允许注册为 HTTP 的 `bkjw.njust.edu.cn/njlgdx/indexsso.jsp` 使用无请求体的 GET 回调，原始票据和 Cookie 按规则传递，Secure Cookie 不降级。其他教务业务页仍升级为 HTTPS，账号密码仍只经 HTTPS 提交。8 次跳转上限不变，异常不自动清 Cookie 或重交密码。诊断记录源/目标协议、是否有票据和教务 service 协议，隐藏所有参数值；超限附最近四跳。

离线 `SessionReuseCheck` 模拟注册 HTTP 回调及去票据后的 Cookie 中转、未注册回调保持 HTTPS、真实循环停止和票据日志脱敏。未用真实账号执行密码提交；最终校方会话仍需手机验证。

## 2026-12-03 首次循环、再次刷新成功

新日志显示 IDS 返回 HTTPS 带票据回调，校方随后依次跳转 HTTP 无票据回调、HTTPS 无票据回调；用户第二次刷新立即成功。只读验证确认当前公开 HTTP SSO 入口会 302 到 HTTPS，因此协议转换本身不能直接认定为失败。

离线使用原版客户端复现了完全相同的四跳循环和“第一次失败、第二次成功”：已有 Path=/ 的旧 JSESSIONID 被导入本地 CookieJar 时人为改成 Path=/njlgdx 且 Secure=true；回调新发的 Path=/ Cookie 未能替换这份合成 Cookie，HTTPS 请求仍优先携带旧值。新值已写入共享 WebView，所以第二次启动客户端反而可成功。

现已删除扁平 Cookie 的属性重建；每一次请求均按完整目标 URL 读取共享 CookieStore，响应的原始 Set-Cookie 完成保存后才跟随下一跳，路径、Domain、Secure、覆盖和删除交给浏览器处理。临时 CookieJar 仅保留本次响应的属性用于验证码交接。兼容 Map 返回值在确有同名不同路径时取浏览器给出的首项，不删除合法 Cookie。HTTP 固定回调限制、8 次上限和不重复提交密码的规则保持。离线新增根路径会话轮换和合法同名不同路径测试；未使用真实账号密码执行校方登录。
