# WoodEarth Downloader

A small Android downloader built around a **data-only plugin system** — no JS engine, no native code, no third-party download core.

[中文](#中文) | English

---

## English

WoodEarth Downloader does one thing: download plain HTTP/HTTPS files fast and reliably. It is not a browser replacement, and it deliberately has **no BitTorrent / magnet support**.

What makes it different is the plugin layer. A plugin is a plain JSON file that either

- **resolves** a page URL into a direct file URL (multi-step HTTP requests + JSON / regex / text extraction), or
- **embeds** the site's own download page in a WebView and takes over the download when you tap it.

Plugins contain **no executable code**, so a broken plugin can never crash the app.

### Highlights

- Multi-connection `Range` downloads. **Segment count and connection count are independent parameters** (8 / 16 / 32 / 64 / custom, max 512, default 32).
- Resume after being killed — progress is persisted at most every 3 seconds.
- Global speed limit shared by all connections (token bucket; zero overhead when disabled).
- Saves to the public `Download` folder through MediaStore with `IS_PENDING`, so **no storage permission is needed** and half-written files never show up in your file manager.
- Foreground service (`dataSync`) plus an on-demand wake lock: downloads keep running when you leave the app.
- WebView plugins forward the page's **cookies and referer** to the engine, so downloads that require a login still work.

### Build

Requires JDK 17 and Android SDK 36. `minSdk` is 29.

```bash
git clone <this repo>
cd woodearth-downloader
echo "sdk.dir=/path/to/Android/Sdk" > local.properties
./gradlew :app:assembleDebug
```

If your project path contains non-ASCII characters, `gradle.properties` already sets `android.overridePathCheck=true`.

### Known limitations

- HTTP/HTTPS direct links only. No BT, no magnet, no HLS/DASH manifest parsing.
- `blob:` and `data:` URLs cannot be intercepted — those files are generated in the page's memory.
- Web plugins depend on the site's markup; when a site is redesigned, the plugin may need updating.
- There is no plugin marketplace. Plugins are installed from a GitHub repo or a local file on purpose, so nobody silently ships code to your device.

### License

[Apache License 2.0](LICENSE) © 2026 WoodEarth

---

## 中文

一个很小的安卓下载器，核心是**纯数据的插件系统** —— 没有 JS 引擎、没有 native 代码、没有套壳第三方下载内核。

它只做一件事：把 HTTP/HTTPS 文件快速、可靠地下下来。它不是浏览器替代品，并且**明确不做 BT / 磁力**。

不一样的地方在插件层。一个插件就是一个 JSON 文件，它要么

- **解析**：把一个页面链接经过若干步 HTTP 请求，用 JSON 路径 / 正则 / 纯文本提取出真实下载地址；
- **内嵌**：直接把站点自己的下载页放进 WebView，你点下载时由 App 接管。

插件里**没有任何可执行代码**，所以插件写坏了最多是不生效，不会把 App 搞崩。

### 功能

- 多连接 `Range` 下载。**分片数和连接数是两个独立参数**（8 / 16 / 32 / 64 / 自定义，上限 512，默认 32）。分片决定切成几块，连接数决定同时下几块，两者互不绑定。
- 断点续传：被系统杀掉后重开继续下，进度最多每 3 秒落盘一次。
- 全局限速：所有连接共享一个令牌桶；不限速时零开销。
- 通过 MediaStore 的 `IS_PENDING` 写入公共 `Download` 目录，**不需要存储权限**，也看不到半截文件。
- 前台服务（`dataSync`）+ 按需唤醒锁：切到后台、锁屏都继续下。
- 网页型插件会把页面的 **Cookie 和 Referer** 透传给下载引擎，需要登录才能下的文件也能下。

### 插件怎么写

插件放在 GitHub 仓库根目录，文件名 `plugin.json`（或与仓库同名的 `<repo>.json`），然后在 App 里「管理 → + → 输入 `owner/repo`」安装；也可以直接把 `.json` 文件导入。

**规则型**：链接 → 直链

```json
{
  "id": "example",
  "name": "示例站点",
  "version": 1,
  "description": "把页面链接解析成直链",
  "match": "https://example\\.com/watch/(\\w+)",
  "steps": [
    {
      "url": "https://example.com/api/media?id=$1",
      "method": "GET",
      "headers": { "Referer": "$url" },
      "extract": { "from": "json", "path": "data.videos.0.url" }
    }
  ]
}
```

**网页型**：内嵌站点页面

```json
{
  "id": "example-web",
  "name": "示例网页插件",
  "type": "web",
  "web": { "url": "https://example.com/download/" }
}
```

**可用变量**（`steps` 的 `url` / `headers` / `body` 里都能用）

| 变量 | 含义 |
|---|---|
| `$url` | 用户输入的原始链接 |
| `$1`..`$n` | `match` 正则的分组 |
| `$prev` | 上一步的提取结果 |
| `{key}` | 插件配置项的值 |

**提取方式**（`extract.from`）

| 值 | 说明 |
|---|---|
| `json` | `path` 是 `a.b.0.c` 形式的路径，数字段按数组下标取 |
| `regex` | `path` 是正则，取 group(1)（没有分组就取整个匹配） |
| `text` | 整个响应体（去首尾空白） |

**配置项**：插件可以声明自己的开关和下拉选项，在插件详情页渲染。

```json
"config": [
  {
    "key": "arch", "label": "架构", "type": "select", "default": "arm64",
    "options": [
      { "value": "arm64", "label": "ARM64" },
      { "value": "x86_64", "label": "x86_64" }
    ]
  },
  { "key": "beta", "label": "包含测试版", "type": "switch", "default": "false" }
]
```

### 编译

需要 JDK 17 和 Android SDK 36，`minSdk` 为 29。

```bash
git clone <本仓库>
cd woodearth-downloader
echo "sdk.dir=/path/to/Android/Sdk" > local.properties
./gradlew :app:assembleDebug
```

工程路径含中文时 AGP 会拒绝编译，`gradle.properties` 里已经打开 `android.overridePathCheck=true`。

### 已知限制

- 只支持 HTTP/HTTPS 直链。没有 BT、没有磁力，也不解析 HLS/DASH 清单。
- `blob:` 和 `data:` 链接拦不到 —— 那种文件是页面在内存里生成的。
- 网页型插件依赖站点结构，站点改版后可能需要更新插件。
- 没有插件市场。插件只能从 GitHub 仓库或本地文件安装，这是刻意的：没有可执行代码，就没有人能悄悄往你设备里塞东西。

### 许可证

[Apache License 2.0](LICENSE) © 2026 WoodEarth
