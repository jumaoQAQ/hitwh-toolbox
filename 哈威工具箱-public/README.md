# 哈威工具箱

哈尔滨工业大学（威海）校园工具箱：大物实验数据计算平台 + 老师评价 / 课程评价 + 长江雨课堂轻客户端。个人非商业项目，与学校官方无关。

线上实例（原作者部署）：https://jumaoqaq.pages.dev

## 目录结构

```
├── backend/          # Cloudflare Worker 后端（单文件 worker.js，零依赖）
├── web/              # 网页端（原生 HTML/JS，无构建步骤）
│   ├── index.html    #   主页 + 更新日志
│   ├── lab.html      #   大物实验平台（15 个实验的计算/图表）
│   ├── rate.html     #   老师评价
│   ├── course.html   #   课程评价
│   └── admin.html    #   管理后台
└── android/          # 安卓客户端（原生 Java，无 Gradle，javac + d8 手动构建）
```

## 后端部署（Cloudflare Pages Functions + D1）

1. 新建 D1 数据库，绑定名为 `DB`
2. 把 `backend/worker.js` 全文复制到 `functions/api/[[path]].js`，并在文件末尾追加一行入口：

   ```js
   export const onRequest = ({request, env}) => handler.fetch(request, env);
   ```

3. 在 Pages 项目 Settings → Variables and Secrets 配置环境变量：

   | 变量 | 说明 |
   |---|---|
   | `DB` | D1 数据库绑定（必填） |
   | `ADMIN_TOKEN` | 管理员口令，一长串随机字符（必填，**仅自己保管**） |
   | `SID_PEPPER` | 学号/邮箱哈希盐，32 字节随机 base64（必填） |
   | `ENC_KEY` | 邮箱/姓名加密密钥，必须 32 字节 base64（必填） |
   | `BREVO_API_KEY` | 邮件验证码发信密钥（配了 `DEV_MODE=1` 可先不填） |
   | `MAIL_FROM` | 发件邮箱（Brevo 里验证过的） |
   | `ALLOW_ORIGIN` | 允许的跨域来源，建议填自己的前端域名 |
   | `AUTO_APPROVE` | 设 1 = 注册即激活；不设则新用户待审核 |
   | `DEV_MODE` | 设 1 = 验证码直接返回在响应里，**仅本地调试，生产千万别开** |

4. 数据表在首次用到时由代码自动创建（懒建表），无需手动执行 schema。

API 全部走 `/api/*`，鉴权用注册/登录返回的 token（HTTP 头），密码为 PBKDF2 加盐存储，学号/邮箱哈希+加密落库。

## 网页部署

`web/` 目录是纯静态文件，任意静态托管即可（原作者用 Cloudflare Pages）。两点说明：

- `lab.html` 引用的 `books/`（课本 PDF）与 `images/`（板书、实验数据表照片）**因版权不随本仓库分发**，请自行放置到同级目录，或删掉对应引用。
- `libs/`（MathJax 等第三方库）同样未包含，建议改用 CDN。

## 安卓客户端

原生 Java 直写 View，无 XML 布局、无 Gradle。`src/` 下 49 个源文件，用 javac + d8 + zipalign + apksigner 手动构建（原作者经 junction 固定路径构建）。API 地址在 `Net.java` 的 `API` 常量，改一行即可指向自己的后端。

## 想做 iOS / 其它客户端？

后端是纯 HTTP API，客户端可自由实现。约定：

- API Base：`https://teacher-rating-api.pages.dev`（原作者实例）或自行部署的地址
- 客户端只做界面，**数据归属与 moderation 归后端部署者**；请勿向原作者索要 `ADMIN_TOKEN` 等任何密钥
- 注册/登录接口见 `worker.js` 的 `/api/auth/*`；验证码走邮箱

## 许可

见 [LICENSE](LICENSE)。课本 PDF、板书照片等第三方版权归原权利方所有，不在本仓库范围内。
