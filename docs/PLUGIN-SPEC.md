# 插件规范

一个插件是一个 zip 包（扩展名 `.wdplugin`）。App 只负责提供能力，界面和流程由插件决定。

```
demo.wdplugin
├── plugin.json     必填
├── icon.png        可选，列表和详情里的图标
├── ui/             可选，代码插件的界面（有它就走 WebView 运行器）
│   └── index.html
└── README.md       可选，导出时会自动生成一份
```

三种插件并存，按包内容自动选择：

| 包里有什么 | 运行方式 |
|---|---|
| `ui/` 目录 + `ui` 字段 | **代码插件**：WebView 跑 `ui/` 下的页面，逻辑走 JS 桥 |
| `steps` 数组 | **规则插件**：App 按步骤发请求、取字段、推送下载 |
| `web.url` | **网页插件**：把站点页面整个嵌进来 |

---

## plugin.json

```json
{
  "id": "quark-web",
  "name": "夸克网盘",
  "version": 1,
  "description": "一句话说明",

  "ui": "index.html",
  "permissions": ["request:*.quark.cn", "download", "login"],

  "author": "你的名字",
  "homepage": "https://你的主页",

  "ua": "pc",
  "login": {
    "type": "web",
    "url": "https://pan.quark.cn/",
    "domains": ["quark.cn"],
    "fresh": true,
    "expiresHint": 7
  }
}
```

### 必填

| 字段 | 说明 |
|---|---|
| `id` | 唯一标识，小写字母/数字/短横线。同一个 id 重新导入就是覆盖升级 |
| `name` | 显示名 |

除此之外**至少要有一样**：`ui`（代码插件）、`steps`（规则插件）、`web.url`（网页插件）。

**网页插件必须显式写 `"type": "web"`**——不写的话默认按规则插件处理，
而规则插件必须有 `steps`，于是导入时会报「缺少必填字段」。`type` 取值：
`rule`（默认）/ `web` / `ui`。

### 通用字段

| 字段 | 类型 | 说明 |
|---|---|---|
| `version` | int | 自己递增，给用户看 |
| `description` | string | 详情页里显示 |
| `author` | string | **建议填**，安装时会显示，用户据此判断来源 |
| `homepage` | string | **建议填**，同上 |
| `ua` | `"pc"` / `"mobile"` / 完整 UA 字符串 | 请求和页面用哪个 UA。网盘多数要 `pc` |
| `permissions` | string[] | 代码插件要用的能力，见下文 |
| `icon.png` | — | 放进包里就行，不用在 json 里声明 |

---

## 代码插件

### 目录

```
ui/index.html      必须，入口（`ui` 字段写的就是它）
ui/app.js          想拆文件就随便拆，相对路径直接引用
ui/style.css
ui/img/xxx.png
```

限制：单个文件 ≤ 512 KB，`ui/` 合计 ≤ 4 MB，文件数 ≤ 40。路径里不能有 `..`。

### 页面从哪来

插件页面跑在 `https://wd.local/` 这个假域名下，映射到包里的 `ui/` 目录：

- `https://wd.local/index.html` → `ui/index.html`
- 相对路径、`localStorage`、`fetch` 都正常
- **外部请求出不去**：要联网只能调 `wd.request`，由 App 代发（没 CORS 限制，还带会话 cookie）

桥接脚本由 App 自动注入到 `<head>`，**页面里不用 include 任何东西**，直接用 `window.wd`。

### 桥 API

```js
// 发请求：带插件会话的 cookie，能看到状态码
const res = await wd.request({
  url: 'https://drive.example.com/api/list',
  method: 'GET',                 // 默认 GET
  headers: { 'X-Foo': 'bar' },   // 可选
  body: 'a=1&b=2',               // 可选，字符串
});
// res = { ok: true, status: 200, body: "...", url: "最终地址" }
// 非 2xx 也会 resolve（status 是 401 就自己判断），只有网络失败才 reject

// 登录：打开原生登录页（扫码/账号密码都行），登完 cookie 自动存进插件的会话
await wd.login.open({
  url: 'https://pan.example.com/',   // 不填就用 plugin.json 里 login.url
  domains: ['example.com'],          // 收哪些域的 cookie，不填按父域
  fresh: true,                       // 可选：先清掉会话再打开（见下面"登录"一节）
});

// 推送下载：App 会自己补上会话里的 Cookie
await wd.download({ url: 直链, name: '文件名.mkv', headers: { Referer: '...' } });

// 清掉这个插件保存的会话（cookie）
await wd.session.clear();

// 会话读写（需 session 权限）：给"自己走 API 登录"的插件用
await wd.session.setCookies({ 'example.com': { sid: 'xxx' } });
const s = await wd.session.get();   // { ok, cookies: { 'example.com': {...} } }

wd.toast('已完成');   // 原生 Toast
wd.log('调试信息');   // 打到 logcat，tag 是 PluginJS/
```

### 权限

`permissions` 里没声明的能力，桥会直接拒绝并抛错。

| 写法 | 含义 |
|---|---|
| `request:*.123pan.com` | 只能请求这个域（含子域） |
| `request:*` | 任意域名 |
| `download` | 调 `wd.download` 推送下载 |
| `login` | 调 `wd.login.open` |
| `session` | 读写插件自己的会话（`wd.session.setCookies` / `get` / `clear`） |
| `clipboard` | 读写剪贴板（预留） |

安装时会把这些逐条列给用户确认，所以别写 `request:*`，写具体域名。

---

## 登录

登录有三种做法，**不是只有一种**。按站点情况选：

| 做法 | 适用 | 手段 |
|---|---|---|
| **① 打开网页登录** | 站点有能用的登录页 | `login.url` + `onNavigate` 规则 / JS 事件 |
| **② 自己走 API 登录** | 有扫码/账号接口，或页面在 WebView 里就是渲染不出来 | `wd.request` + `wd.session.setCookies` |
| **③ 清会话兜底** | 前两条都不灵 | `fresh: true` |

### 分工（重要）

**App 不认识任何站点。** 它只做两件事：

1. **报事实**：页面要跳到哪了、加载完了
2. **给动作**：收会话并关闭、退回上一页、在页面里执行脚本

**什么时候算登录成功、跳到某个地址该不该退、页面什么时候收掉——这些是站点知识，只有插件知道。**
所以 App 里没有任何 `if (url.contains("/list"))` 这种判断，也不会因为"看着像登录成功"就自己关页面，全部由插件点名。

### ① 网页登录

**`url` 必须是"在这里能完成登录"的页面。**

#### 声明式插件：用 `onNavigate` 规则

```json
"login": {
  "type": "web",
  "url": "https://pan.example.com/",
  "domains": ["example.com"],

  "script": "document.querySelector('.login-entry')?.click()",

  "onNavigate": [
    { "match": "/list", "actions": ["harvest", "close"] },
    { "match": "/pay",  "actions": ["back"] },
    { "match": "/download-app", "actions": ["script"],
      "script": "document.querySelector('.close')?.click()" }
  ]
}
```

按顺序匹配，**第一条命中生效**，都不命中就正常加载。`match` 是子串匹配（忽略大小写）。

#### cookie 收不全怎么办

`domains` 只是"会话归属于哪个域"，**不是"cookie 从哪收"**。阿里系这种登录走通行证、
cookie 落在 `passport.*` / `taobao.com` 的站点，只按 `domains` 收会一条都拿不到。

- **`cookieDomains`**：额外要收的域，显式列出来
- **`harvestVisited`**（默认 `true`）：把「登录过程中访问过的所有域」都收一遍。
  扫码常常跳到别的域再回来，cookie 就留在那儿

```json
"login": {
  "url": "https://www.aliyundrive.com/sign/in",
  "domains": ["aliyundrive.com"],
  "cookieDomains": ["alipan.com", "taobao.com", "mmstat.com"]
}
```

#### 「完成」按钮不判断成败

点「完成」只做一件事：**把能拿到的 cookie 都收走，然后关掉页面**。收不到也关，只提示一句。

App 不检查"够不够登录"——各站判定方式差太远（有的看 cookie 名、有的要跳转后才写、
阿里系压根不在同一个域），所以**这件事交给你**：

- 声明式插件：`onNavigate` 用 `["harvest","close"]` 自己定义什么时候算完；用户点「完成」只是兜底
- 代码插件：`harvest()` 和 `open()` 都返回 `cookies` 条数，够不够你自己判断

```js
const r = await wd.login.open({ url: 'https://www.aliyundrive.com/sign/in' });
if (r.cookies === 0) wd.toast('没拿到登录态，再试一次？');
```

**`actions` 是动作表，每个动作都独立，App 不会替你做下一步：**

| `action` | 含义 |
|---|---|
| `harvest` | 把当前页面的 cookie 收进会话。**不关页面** |
| `close` | 关掉登录页。**不收会话** |
| `back` | 退回 `login.url` |
| `script` | 在页面里执行 `script`（执行后页面继续加载） |
| `ignore` | 什么都不做 |

想"登录成功就收会话并关页"，就两个都写上：`["harvest", "close"]`。
只写 `harvest`，页面会留着，用户可以继续操作；只写 `close`，那就什么都不存直接关。

> 夸克这类站点：扫码确认后会跳 `/list`，规则写 `["harvest","close"]` 就能自动结束登录，不用等用户点「完成」。

#### 代码插件：用事件

```js
// 页面跳到哪 = 事实；收不收、关不关 = 你自己决定
wd.login.onNavigate(async (url) => {
  if (url.includes('/list')) {
    await wd.login.harvest();      // 只收会话
    wd.login.close();              // 关页面（不想关就留着）
  }
  if (url.includes('/pay')) wd.login.close();   // 直接放弃
  if (url.includes('/download-app')) {
    wd.login.script("document.querySelector('.close')?.click()");
  }
});

await wd.login.open({
  url: 'https://pan.example.com/',
  script: "document.querySelector('.login-entry')?.click()",       // 加载完执行一次
});
```

| API | 作用 |
|---|---|
| `wd.login.open({url, script, fresh, domains, cookieDomains})` | 打开登录页，**关闭时** resolve，带 `cookies` 条数 |
| `wd.login.onNavigate(cb)` | 页面每次跳转回调一次，参数是地址 |
| `wd.login.harvest()` | 收会话并保存，返回 `{ok, cookies}`。**不关页面**，也不判成败 |
| `wd.login.close()` | 关掉登录页。**不收会话** |
| `wd.login.script(js)` | 在当前登录页执行一段 JS |

### ② 自己走 API 登录（完全不用网页）

适合扫码登录：拿二维码 → 轮询到确认 → 拿到凭据写进会话，全程不打开任何页面。

```js
// 1. 拿二维码
const qr = await wd.request({ url: 'https://api.example.com/qr/token' });
const { token, qrUrl } = JSON.parse(qr.body).data;

// 2. 把 qrUrl 画成二维码（用你自己的库），轮询状态
let cookie = null;
for (let i = 0; i < 60; i++) {
  await new Promise((r) => setTimeout(r, 2000));
  const st = await wd.request({ url: 'https://api.example.com/qr/poll?token=' + token });
  const s = JSON.parse(st.body).data;
  if (s.status === 2) { cookie = s.cookie; break; }   // 已确认
  if (s.status === 3) throw new Error('二维码过期，请刷新');
}

// 3. 把凭据写进会话，后面 wd.request / wd.download 自动带上
await wd.session.setCookies({ 'example.com': cookie });
```

```js
await wd.session.get();            // { ok, cookies: { "example.com": {...} } }
await wd.session.setCookies({ "example.com": { "sid": "xxx" } });
await wd.session.clear();
```

需要 `session` 权限。

### ③ 清会话兜底：`fresh`

```json
"login": { "type": "web", "url": "...", "fresh": true }
```

打开登录页前清掉 WebView 的 cookie，强制从"没登录"开始。

**这是最后的手段**：它碰到的是站点行为（跳去已登录页），治不了站点本身。优先用 `onNavigate` 的 `back` / `done` 规则——那个只处理跳转，会话还能保留。

---

## 规则插件（无界面）

只写 `steps`，App 用内置页面（链接输入框 + 文件列表）跑流程。

```json
{
  "match": "^https?://pan\\.example\\.com/s/([A-Za-z0-9]+)",
  "steps": [
    {
      "url": "https://pan.example.com/api/share?key=$1",
      "extract": { "from": "json", "path": "data.list[*]", "all": true,
                   "fields": { "name": "name", "id": "id", "size": "size" } }
    },
    {
      "loop": { "over": "list", "as": "f" },
      "name": "$f.name",
      "steps": [ { "url": "https://pan.example.com/api/dl", "method": "POST",
                   "body": "id=$f.id",
                   "extract": { "from": "json", "path": "data.url" } } ]
    }
  ]
}
```

`match` 的捕获组在 URL 里用 `$1`、`$2` 引用；变量用 `{key}`（配置项）或 `$name`（前面存下的）。

---

## 排查

| 现象 | 先看 |
|---|---|
| 插件导入了但列表里没有 | 导入时的错误提示；`id` 是不是被判重复 |
| 打开插件页一片空白 | 页面里 `wd.log()` 有没有输出；`adb logcat -s PluginJS/` |
| 登录页空白 | 换「手机版」或「浏览器」按钮试；站点是否只给桌面版；用 `onNavigate` 规则处理跳转；再不行走 API 登录 |
| 请求 401 | 没登录 / 会话过期 / 该站点要 PC UA |
| 下载 403 | 直链要 Cookie 或 Referer，`wd.download` 已自动带 Cookie，Referer 要自己给 |

---

## 打包

```bash
zip -r demo.wdplugin plugin.json icon.png ui/ README.md
```

（`.wdplugin` 就是普通 zip，改成这个扩展名而已。）

放到手机里：**管理 → 右上角 + → 从插件包导入**，选文件即可。
