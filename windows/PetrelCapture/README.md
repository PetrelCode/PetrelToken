# PetrelCapture（Windows 登录捕获）

把 App 探针页的「网页登录抓接口」搬到 Windows：内置 WebView2 打开 `www.trae.cn/dashboard`，
在 document-start 注入采集脚本，钩住 `fetch` / `XMLHttpRequest`，把关键接口（含登录、鉴权路径）
的 URL、方法、请求头、请求体、响应体回传到右侧列表，支持复制、导出 JSON、复制 Cookie 与本机日志。

## 运行

需要 Windows 10/11、.NET 8 Desktop Runtime 与 Microsoft Edge WebView2 Runtime（Win11 自带，Win10 一般随 Edge 安装）。

```powershell
cd windows\PetrelCapture
dotnet run -c Release
```

或直接运行构建产物：

```powershell
dotnet build -c Release
.\bin\Release\net8.0-windows\PetrelCapture.exe
```

## 使用

1. 启动后程序自动打开 `https://www.trae.cn/dashboard`，未登录会跳到 `accounts.doubao.com` 统一登录页；
   登录页与登录后的 `api.trae.cn` 接口都会被采集，按页面提示完成登录即可。
2. 页面产生的接口请求会实时出现在右侧「已捕获」列表；选中一条即可查看请求头、请求体、响应头与响应体。
   iframe 内的请求（例如 `accounts.doubao.com` 里的手机号/短信登录表单）同样会采集。
3. 默认只抓关键接口（`usage`、`credit`、`pay`、`account`、`profile`、`login`、`auth`、`token`、`userinfo` 等），
   勾选「全部请求」可抓页面全部 fetch / XHR。
4. 默认对 `authorization`、`token`、`cookie`、`sign` 等请求头脱敏（只保留长度与前缀）；
   取消「敏感头脱敏」可记录原文（仅保存在本机）。
5. 页面脚本读不到 HttpOnly Cookie，需要登录态时点「复制 Cookie」，会复制 `trae.cn` / `trae.ai` 域的 Cookie 整串；
   「清除 Cookie」可清掉内置浏览器登录态重新走一遍登录流程。
6. 「导出」保存与 App 相同结构的 JSON（`ts` / `method` / `status` / `url` / `reqBody` / `headers` / `respHeaders` / `body`），
   响应头包含页面 JS 可见的部分（如 `x-flow-key`、`suite-session-key`）。

## 数据位置

- 捕获、导航与运行日志：`%LOCALAPPDATA%\PetrelCapture\logs\probe.log`（超过 2MB 滚动为 `probe.1.log`）
- WebView2 用户数据（Cookie、缓存）：`%LOCALAPPDATA%\PetrelCapture\WebView2`
- 没有后端服务器，数据只留在本机。

## 与 App 版的对应关系

| App（Android） | Windows |
| --- | --- |
| `HookScript.kt` | `HookScript.cs`（桥改为 `window.chrome.webview.postMessage`，选项运行期可切） |
| `ProbeWebView.kt` | `MainForm.cs` 中 WebView2 初始化、document-start 注入与来源校验 |
| `CaptureStore.kt` | `CaptureStore.cs` + `Capture.cs` |
| `ProbeLog.kt` | `ProbeLog.cs` |
| `ProbeScreen.kt` | `MainForm.cs` 界面 |
