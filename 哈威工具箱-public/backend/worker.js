/**
 * 老师评价系统 · Cloudflare Worker 后端（单文件，零依赖）
 *
 * 绑定 / 变量（控制台 → Settings → Variables and Secrets）：
 *   DB            D1 数据库绑定        必填
 *   ADMIN_TOKEN   管理员口令           必填（随便一长串随机字符）
 *   SID_PEPPER    学号/邮箱哈希盐      必填（32 字节随机 base64）
 *   ENC_KEY       邮箱/姓名加密密钥    必填（必须 32 字节 base64）
 *   BREVO_API_KEY 发信服务密钥         必填（除非 DEV_MODE=1）
 *   MAIL_FROM     发件邮箱             必填（Brevo 里验证过的邮箱）
 *   MAIL_FROM_NAME 发件人名称          选填
 *   ALLOW_ORIGIN  允许的站点           选填，默认 *；填 https://jumaoqaq.pages.dev
 *   SID_FROM_EMAIL 设为 1 时要求 邮箱前缀 === 学号（学校邮箱就是学号时打开）
 *   AUTO_APPROVE  设为 1 时注册即激活；否则新用户为 pending 待你审核
 *   DEV_MODE      设为 1 时验证码直接返回在响应里（仅本地测试用，别在生产开）
 */

const PBKDF2_ITER = 50000;
const SESSION_TTL_MS = 30 * 24 * 3600 * 1000;
const CODE_TTL_MS = 10 * 60 * 1000;
const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/;
const SID_RE = /^[A-Za-z0-9]{4,20}$/;

// 课程重名的固定提示（需求卡 2 · 决定 #2，文案不要改）
const COURSE_DUP_MSG =
  '已有同名课程；若确实是不同专业的两门同名课，请把专业写进课程名，例如「大学物理（机械）」';

const enc = new TextEncoder();
const dec = new TextDecoder();

/* ------------------------------- 入口 ------------------------------- */

const handler = {
  async fetch(request, env) {
    if (request.method === 'OPTIONS') {
      return withCors(request, env, new Response(null, { status: 204 }));
    }
    const missing = ['DB', 'SID_PEPPER', 'ENC_KEY', 'ADMIN_TOKEN'].filter((k) => !env[k]);
    // 健康检查必须放在配置检查前面：刚部署、还没配变量时也要能测连通性
    if (new URL(request.url).pathname.replace(/\/+$/, '') === '/api/health') {
      return withCors(request, env, json({ ok: true, configured: missing.length === 0, missing, time: Date.now() }));
    }
    if (missing.length) {
      return json({ error: 'not_configured', message: '还差这些变量没配：' + missing.join(', ') }, 500);
    }
    let res;
    try {
      res = await route(request, env);
    } catch (err) {
      if (err instanceof HttpError) {
        res = json({ error: err.code, message: err.message }, err.status);
      } else {
        console.error('unhandled:', err && err.stack ? err.stack : err);
        res = json({ error: 'server_error', message: '服务器开小差了，请稍后再试' }, 500);
      }
    }
    return withCors(request, env, res);
  },
};

async function route(req, env) {
  const url = new URL(req.url);
  const p = url.pathname.replace(/\/+$/, '') || '/';
  const m = req.method;

  if (p === '/api/config' && m === 'GET') return publicConfig(env);

  // 雨课堂题图代理：App 直连雨课堂 CDN 在部分运营商网络下会整批卡死，
  // 走 CF 边缘中转（路径干净 + edge 缓存，题图是静态资源）
  if (p === '/api/imgproxy' && m === 'GET') return imgProxy(url);

  if (p === '/api/auth/send-code' && m === 'POST') return sendCode(req, env);
  if (p === '/api/auth/register' && m === 'POST') return register(req, env);
  if (p === '/api/auth/login' && m === 'POST') return login(req, env);
  if (p === '/api/auth/logout' && m === 'POST') return logout(req, env);
  if (p === '/api/me' && m === 'GET') return me(req, env);

  if (p === '/api/contribution' && m === 'GET') return myContribution(req, env);
  if (p === '/api/contribution/rank' && m === 'GET') return contributionRank(req, env);
  if (p === '/api/bonus' && m === 'POST') return giveBonus(req, env);

  if (p === '/api/teachers' && m === 'GET') return listTeachers(env, url.searchParams.get('sort'));
  if (p === '/api/teachers' && m === 'POST') return createTeacher(req, env);

  let hit = p.match(/^\/api\/teachers\/(\d+)$/);
  if (hit && m === 'GET') return teacherDetail(req, env, Number(hit[1]));
  if (hit && m === 'DELETE') return deleteTeacher(req, env, Number(hit[1]));
  hit = p.match(/^\/api\/teachers\/(\d+)\/merge$/);
  if (hit && m === 'POST') return mergeTeacher(req, env, Number(hit[1]));

  if (p === '/api/feedback' && m === 'POST') return createFeedback(req, env);
  if (p === '/api/feedback' && m === 'GET') return listFeedback(req, env);
  hit = p.match(/^\/api\/feedback\/(\d+)\/reply$/);
  if (hit && m === 'POST') return replyFeedback(req, env, Number(hit[1]));
  hit = p.match(/^\/api\/feedback\/(\d+)$/);
  if (hit && m === 'DELETE') return deleteFeedback(req, env, Number(hit[1]));

  if (p === '/api/auth/admin-bootstrap' && m === 'POST') return adminBootstrap(req, env);

  // ---- 课程评价（与老师评价并存，各自独立的表与接口）----
  if (p === '/api/courses' && m === 'GET') return listCourses(env, url.searchParams.get('sort'));
  if (p === '/api/courses' && m === 'POST') return createCourse(req, env);
  if (p === '/api/courses/import' && m === 'POST') return importCourses(req, env);
  hit = p.match(/^\/api\/courses\/(\d+)$/);
  if (hit && m === 'GET') return courseDetail(req, env, Number(hit[1]));
  if (hit && m === 'PATCH') return updateCourse(req, env, Number(hit[1]));
  if (hit && m === 'DELETE') return deleteCourse(req, env, Number(hit[1]));

  if (p === '/api/course-reviews' && m === 'POST') return saveCourseReview(req, env);
  hit = p.match(/^\/api\/course-reviews\/(\d+)$/);
  if (hit && m === 'DELETE') return removeCourseReview(req, env, Number(hit[1]));
  hit = p.match(/^\/api\/course-reviews\/(\d+)\/like$/);
  if (hit && m === 'POST') return toggleLike(req, env, 'c', Number(hit[1]));

  if (p === '/api/course-replies' && m === 'POST') return createCourseReply(req, env);
  hit = p.match(/^\/api\/course-replies\/(\d+)$/);
  if (hit && m === 'DELETE') return removeCourseReply(req, env, Number(hit[1]));

  if (p === '/api/reviews' && m === 'POST') return saveReview(req, env);
  hit = p.match(/^\/api\/reviews\/(\d+)$/);
  if (hit && m === 'DELETE') return removeReview(req, env, Number(hit[1]));
  hit = p.match(/^\/api\/reviews\/(\d+)\/like$/);
  if (hit && m === 'POST') return toggleLike(req, env, 't', Number(hit[1]));

  if (p === '/api/replies' && m === 'POST') return createReply(req, env);
  hit = p.match(/^\/api\/replies\/(\d+)$/);
  if (hit && m === 'DELETE') return removeReply(req, env, Number(hit[1]));

  if (p === '/api/notifications' && m === 'GET') return listNotifications(req, env);
  if (p === '/api/badge' && m === 'GET') return badgeCounts(req, env);

  if (p === '/api/me/password' && m === 'POST') return changePassword(req, env);
  if (p === '/api/me/profile' && m === 'POST') return updateProfile(req, env);

  // ---- 使用统计（App 启动上报 + 管理员看板，交接文档 6.7）----
  if (p === '/api/stats/ping' && m === 'POST') return statsPing(req, env);
  if (p === '/api/stats/overview' && m === 'GET') return statsOverview(req, env);

  // ---- 用户数据同步（网页↔安卓，交接文档 6.3）----
  if (p === '/api/data' && m === 'GET') return dataPull(req, env, url.searchParams.get('since'));
  if (p === '/api/data' && m === 'PUT') return dataPush(req, env);

  if (p === '/api/users' && m === 'GET') return listMembers(req, env);
  hit = p.match(/^\/api\/users\/(\d+)\/password$/);
  if (hit && m === 'POST') return resetPassword(req, env, Number(hit[1]));
  hit = p.match(/^\/api\/users\/(\d+)$/);
  if (hit && m === 'DELETE') return deleteMember(req, env, Number(hit[1]));

  if (p === '/api/reports' && m === 'GET') return listReports(req, env);
  hit = p.match(/^\/api\/reports\/(\d+)$/);
  if (hit && m === 'DELETE') return deleteReport(req, env, Number(hit[1]));

  if (p === '/api/reports' && m === 'POST') return createReport(req, env);

  if (p.startsWith('/api/admin/')) return adminRoute(req, env, p, m);

  throw new HttpError(404, 'not_found', '接口不存在');
}

/* ------------------------------ 注册登录 ----------------------------- */

async function sendCode(req, env) {
  throw new HttpError(400, 'email_disabled', '已经关闭邮箱验证，直接注册就行');
  // eslint-disable-next-line no-unreachable
  const b = await body(req);
  const email = String(b.email || '').trim().toLowerCase();
  const sid = String(b.sid || '').trim();
  if (!EMAIL_RE.test(email)) throw new HttpError(400, 'bad_email', '邮箱格式不对');
  if (!SID_RE.test(sid)) throw new HttpError(400, 'bad_sid', '学号格式不对（4-20 位字母或数字）');

  if (env.SID_FROM_EMAIL === '1' && email.split('@')[0] !== sid) {
    throw new HttpError(400, 'sid_email_mismatch', '学号要和自己学校邮箱的前缀一致，例如 2023123456@xxx.edu.cn');
  }

  const ip = clientIp(req);
  await limit(env, 'code:ip:' + ip, 5, 3600);
  await limit(env, 'code:mail:' + email, 1, 60);

  const sidHash = await hmacHex(sid, env.SID_PEPPER);
  const emailHash = await hmacHex(email, env.SID_PEPPER);

  if (await env.DB.prepare('SELECT 1 FROM users WHERE sid_hash=?').bind(sidHash).first()) {
    throw new HttpError(409, 'sid_taken', '这个学号已经注册过了，直接登录吧');
  }
  if (await env.DB.prepare('SELECT 1 FROM users WHERE email_hash=?').bind(emailHash).first()) {
    throw new HttpError(409, 'email_taken', '这个邮箱已经注册过了，直接登录吧');
  }

  const code = randomDigits(6);
  const now = Date.now();
  await env.DB.prepare('UPDATE email_codes SET used=1 WHERE email_hash=? AND used=0').bind(emailHash).run();
  await env.DB.prepare(
    'INSERT INTO email_codes (email_hash, code_hash, expires_at, tries, used, created_at) VALUES (?,?,?,0,0,?)'
  ).bind(emailHash, await sha256hex(code + ':' + emailHash), now + CODE_TTL_MS, now).run();

  await sendMail(
    env,
    email,
    '老师评价 · 注册验证码',
    '<div style="font:15px/1.8 system-ui,sans-serif;color:#2d3748">' +
      '你的验证码是 <b style="font-size:22px;letter-spacing:4px;color:#2b6cb0">' + code + '</b><br>' +
      '10 分钟内有效。如果不是你本人操作，忽略这封邮件即可。</div>'
  );

  return json(env.DEV_MODE === '1' ? { ok: true, dev_code: code } : { ok: true });
}

async function register(req, env) {
  const b = await body(req);
  const nickname = cleanNickname(b.nickname);
  const password = String(b.password || '');

  if (password.length < 8) throw new HttpError(400, 'weak_password', '密码至少 8 位');

  await limit(env, 'reg:ip:' + clientIp(req), 5, 3600);

  const sidHash = await hmacHex('nick:' + nickname, env.SID_PEPPER);
  if (await env.DB.prepare('SELECT 1 FROM users WHERE sid_hash=?').bind(sidHash).first()) {
    throw new HttpError(409, 'sid_taken', '这个昵称已经被用了，换一个');
  }

  const salt = randomB64(16);
  const pwHash = await pbkdf2(password, salt);
  const seqRow = await env.DB.prepare('SELECT COALESCE(MAX(seq),0)+1 AS n FROM users').first();
  const seq = seqRow && seqRow.n ? seqRow.n : 1;

  let userId;
  try {
    const r = await env.DB.prepare(
      'INSERT INTO users (sid_hash, sid_tail, email_hash, email_enc, nickname, realname_enc, pw_hash, pw_salt, status, is_admin, seq, created_at) ' +
        'VALUES (?,?,?,?,?,?,?,?,?,?,?,?)'
    ).bind(
      sidHash,
      nickname.slice(-2),
      'na:' + sidHash,
      '',
      nickname,
      null,
      pwHash,
      salt,
      'active',
      0,
      seq,
      Date.now()
    ).run();
    userId = r.meta.last_row_id;
  } catch (e) {
    const msg = String((e && e.message) || e);
    if (/UNIQUE/i.test(msg)) throw new HttpError(409, 'taken', '这个昵称已经被用了');
    throw e;
  }

  const token = await newSession(env, userId);
  await audit(env, 'user:' + userId, 'register', 'users', String(userId));
  return json({ ok: true, token, user: { id: userId, seq, nickname, is_admin: 0, status: 'active' } });
}

function publicConfig() {
  return json({ ok: true, mode: 'open' });
}

async function login(req, env) {
  const b = await body(req);
  const name = String(b.nickname || b.sid || '').trim();
  const password = String(b.password || '');
  if (!name || !password) throw new HttpError(400, 'bad_input', '请填写昵称和密码');

  const sidHash = await hmacHex('nick:' + name, env.SID_PEPPER);
  await limit(env, 'login:ip:' + clientIp(req), 30, 900);
  await limit(env, 'login:sid:' + sidHash.slice(0, 16), 10, 900);

  const u = await env.DB.prepare('SELECT * FROM users WHERE sid_hash=?').bind(sidHash).first();
  if (!u) throw new HttpError(401, 'bad_login', '昵称或密码不对');
  const okPw = (await pbkdf2(password, u.pw_salt)) === u.pw_hash;
  if (!okPw) throw new HttpError(401, 'bad_login', '昵称或密码不对');

  let status = u.status;
  if (status === 'banned') {
    if (u.ban_until && u.ban_until <= Date.now()) {
      await env.DB.prepare("UPDATE users SET status='active', ban_until=NULL, ban_reason=NULL WHERE id=?").bind(u.id).run();
      status = 'active';
    } else {
      const when = u.ban_until ? new Date(u.ban_until).toLocaleString('zh-CN') : '永久';
      throw new HttpError(403, 'banned', '你的账号已被限制（' + when + '）' + (u.ban_reason ? '：' + u.ban_reason : ''));
    }
  }

  const token = await newSession(env, u.id);
  return json({ ok: true, token, user: { id: u.id, seq: u.seq, nickname: u.nickname, is_admin: u.is_admin || 0, status } });
}

async function logout(req, env) {
  const token = bearer(req);
  if (token) await env.DB.prepare('DELETE FROM sessions WHERE token_hash=?').bind(await sha256hex(token)).run();
  return json({ ok: true });
}

async function me(req, env) {
  const u = await currentUser(req, env);
  if (!u) throw new HttpError(401, 'unauthorized', '请先登录');
  const mine = await env.DB.prepare(
    'SELECT r.id, r.teacher_id, r.body, r.rating, r.status, r.created_at, r.updated_at, t.name AS teacher_name ' +
      'FROM reviews r JOIN teachers t ON t.id=r.teacher_id WHERE r.user_id=? ORDER BY r.updated_at DESC'
  ).bind(u.id).all();
  return json({
    ok: true,
    user: { id: u.id, seq: u.seq, nickname: u.nickname, is_admin: u.is_admin || 0, status: statusOf(u) },
    reviews: mine.results || [],
  });
}

/* ------------------------------ 贡献值（2.3.1） ---------------------------- */

// 贡献值 = 加入天数×1 + 发评价×1.5 + 添加老师/课程×1。
// 排行榜每天更新一次：结果缓存进 contribution_rank 缓存表，距上次计算
// 超过 24h 才重算（用户要求不用实时刷新）。
let contribReady = false;
async function ensureContributionTables(env) {
  if (contribReady) return;
  await env.DB.batch([
    env.DB.prepare(
      'CREATE TABLE IF NOT EXISTS contribution_rank (' +
        'slot TEXT PRIMARY KEY, computed_at INTEGER NOT NULL, payload TEXT NOT NULL)'
    ),
    // 反馈/举报奖励分流水：UNIQUE(kind, ref_id) 保证一条记录只加一次分
    env.DB.prepare(
      'CREATE TABLE IF NOT EXISTS bonus_log (' +
        'id INTEGER PRIMARY KEY AUTOINCREMENT, user_id INTEGER NOT NULL, ' +
        'kind TEXT NOT NULL, ref_id INTEGER NOT NULL, points REAL NOT NULL, ' +
        'created_at INTEGER NOT NULL, UNIQUE(kind, ref_id))'
    ),
  ]);
  // 老库补列：feedback/reports 标记是否已加过分（列已存在时 ALTER 会抛错，吞掉）
  for (const t of ['feedback', 'reports']) {
    try {
      await env.DB.prepare('ALTER TABLE ' + t + ' ADD COLUMN scored INTEGER DEFAULT 0').run();
    } catch (e) { /* 列已存在 */ }
  }
  contribReady = true;
}

async function contributionStats(env, u) {
  const days = Math.max(1, Math.floor((Date.now() - u.created_at) / 86400000) + 1);
  const rv = await env.DB.prepare(
    "SELECT (SELECT COUNT(*) FROM reviews WHERE user_id=?1 AND status='approved') + " +
      "(SELECT COUNT(*) FROM course_reviews WHERE user_id=?1 AND status='approved') AS n"
  ).bind(u.id).first();
  const ad = await env.DB.prepare(
    "SELECT (SELECT COUNT(*) FROM teachers WHERE created_by=?1 AND status='approved') + " +
      "(SELECT COUNT(*) FROM courses WHERE created_by=?1 AND status='approved') AS n"
  ).bind(u.id).first();
  const reviews = (rv && rv.n) || 0;
  const adds = (ad && ad.n) || 0;
  const bo = await env.DB.prepare(
    'SELECT COALESCE(SUM(points),0) AS n FROM bonus_log WHERE user_id=?1'
  ).bind(u.id).first();
  const bonus = Math.round(((bo && bo.n) || 0) * 10) / 10;
  const score = Math.round((days + reviews * 1.5 + adds + bonus) * 10) / 10;
  return { days, reviews, adds, bonus, score };
}

// 我自己的贡献值明细（现算，只有一行查询，不缓存）
async function myContribution(req, env) {
  const u = await requireActive(req, env);
  await ensureContributionTables(env);
  const s = await contributionStats(env, u);
  return json({ ok: true, contribution: s });
}

// 管理员给反馈/举报的提交者加贡献值：反馈建议 +3、举报 +1（分值前端给，后端限 0~10）。
// UNIQUE(kind, ref_id) + scored 标记双保险，一条记录只能加一次。
async function giveBonus(req, env) {
  const u = await currentUser(req, env);
  if (!u || !u.is_admin) throw new HttpError(403, 'forbidden', '只有管理员能加分');
  await ensureContributionTables(env);
  const b = await body(req);
  const kind = String(b.kind || '');
  const id = Number(b.id) || 0;
  const points = Number(b.points) || 0;
  if (kind !== 'feedback' && kind !== 'report') throw new HttpError(400, 'bad_kind', '类型不对');
  if (!(points > 0 && points <= 10)) throw new HttpError(400, 'bad_points', '分值要在 0~10 之间');
  const table = kind === 'feedback' ? 'feedback' : 'reports';
  const row = await env.DB.prepare('SELECT id, user_id, scored FROM ' + table + ' WHERE id=?')
    .bind(id).first();
  if (!row) throw new HttpError(404, 'not_found', '记录不存在');
  if (row.scored) return json({ ok: true, scored: true, message: '这条已经加过分了' });
  if (!row.user_id) throw new HttpError(400, 'no_user', '提交者已注销，没法加分');
  const tu = await env.DB.prepare("SELECT id FROM users WHERE id=? AND status='active'")
    .bind(row.user_id).first();
  if (!tu) throw new HttpError(400, 'no_user', '提交者已注销，没法加分');
  await env.DB.batch([
    env.DB.prepare(
      'INSERT OR IGNORE INTO bonus_log (user_id, kind, ref_id, points, created_at) VALUES (?,?,?,?,?)'
    ).bind(row.user_id, kind, id, points, Date.now()),
    env.DB.prepare('UPDATE ' + table + ' SET scored=1 WHERE id=?').bind(id),
  ]);
  await audit(env, 'admin:' + u.id, 'bonus_' + kind, table, String(id) + '+' + points);
  return json({ ok: true, scored: true, points });
}

// 贡献值排行榜：全站前十，24h 缓存
async function contributionRank(req, env) {
  await ensureContributionTables(env);
  const u = await requireActive(req, env);
  const now = Date.now();
  const cached = await env.DB.prepare(
    'SELECT computed_at, payload FROM contribution_rank WHERE slot=?'
  ).bind('top').first();
  let list = null;
  let updatedAt = 0;
  if (cached) {
    try { list = JSON.parse(cached.payload); updatedAt = cached.computed_at; } catch (e) { list = null; }
  }
  if (!Array.isArray(list) || !list.length || now - updatedAt >= 86400000) {
    const rows = await env.DB.prepare(
      "SELECT u.id, u.nickname, u.created_at, " +
        "(SELECT COUNT(*) FROM reviews r WHERE r.user_id=u.id AND r.status='approved') + " +
        "(SELECT COUNT(*) FROM course_reviews cr WHERE cr.user_id=u.id AND cr.status='approved') AS reviews, " +
        "(SELECT COUNT(*) FROM teachers t WHERE t.created_by=u.id AND t.status='approved') + " +
        "(SELECT COUNT(*) FROM courses c WHERE c.created_by=u.id AND c.status='approved') AS adds, " +
        "(SELECT COALESCE(SUM(b.points),0) FROM bonus_log b WHERE b.user_id=u.id) AS bonus " +
        "FROM users u WHERE u.status='active'"
    ).all();
    list = (rows.results || []).map((r) => {
      const days = Math.max(1, Math.floor((now - r.created_at) / 86400000) + 1);
      const bonus = Math.round((r.bonus || 0) * 10) / 10;
      return {
        id: r.id, nickname: r.nickname, days,
        reviews: r.reviews || 0, adds: r.adds || 0, bonus,
        score: Math.round((days + (r.reviews || 0) * 1.5 + (r.adds || 0) + bonus) * 10) / 10,
      };
    }).sort((a, b) => b.score - a.score).slice(0, 10);
    updatedAt = now;
    await env.DB.prepare(
      'INSERT INTO contribution_rank (slot, computed_at, payload) VALUES (?,?,?) ' +
        'ON CONFLICT(slot) DO UPDATE SET computed_at=excluded.computed_at, payload=excluded.payload'
    ).bind('top', now, JSON.stringify(list)).run();
  }
  return json({ ok: true, list, updated_at: updatedAt, me: u.id });
}

/* ------------------------------ 老师 / 评价 ---------------------------- */

async function listTeachers(env, sort) {
  const order =
    sort === 'count'
      ? 'n DESC, (avg_rating IS NULL) ASC, avg_rating DESC, t.id ASC'
      : sort === 'new'
        ? '(last_at IS NULL) ASC, last_at DESC, t.id ASC'
        : '(avg_rating IS NULL) ASC, avg_rating DESC, n DESC, t.id ASC';
  const rs = await env.DB.prepare(
    'SELECT t.id, t.name, t.subject, ' +
      "SUM(CASE WHEN r.status='approved' THEN 1 ELSE 0 END) AS n, " +
      "AVG(CASE WHEN r.status='approved' THEN r.rating END) AS avg_rating, " +
      "MAX(CASE WHEN r.status='approved' THEN r.updated_at END) AS last_at " +
      'FROM teachers t LEFT JOIN reviews r ON r.teacher_id=t.id ' +
      "WHERE t.status='approved' GROUP BY t.id ORDER BY " + order
  ).all();
  const teachers = (rs.results || []).map((t) => ({
    id: t.id,
    name: t.name,
    subject: t.subject,
    n: t.n || 0,
    avg: t.avg_rating == null ? null : Math.round(t.avg_rating * 10) / 10,
    last_at: t.last_at || null,
  }));
  return json({ ok: true, teachers });
}

async function teacherDetail(req, env, id) {
  const t = await env.DB.prepare("SELECT id, name, subject FROM teachers WHERE id=? AND status='approved'").bind(id).first();
  if (!t) throw new HttpError(404, 'not_found', '没有这位老师');
  await ensureLikeTables(env);
  const me = await currentUser(req, env);
  const rs = await env.DB.prepare(
    "SELECT r.id, r.body, r.rating, r.created_at, r.updated_at, r.user_id, u.nickname, u.seq, " +
      '(SELECT COUNT(*) FROM review_likes l WHERE l.review_id=r.id) AS likes, ' +
      'EXISTS(SELECT 1 FROM review_likes l2 WHERE l2.review_id=r.id AND l2.user_id=?) AS liked ' +
      'FROM reviews r JOIN users u ON u.id=r.user_id ' +
      "WHERE r.teacher_id=? AND r.status='approved' " +
      "ORDER BY (r.body='') ASC, likes DESC, r.updated_at DESC LIMIT 200"
  ).bind(me ? me.id : 0, id).all();
  const rows = rs.results || [];
  const ids = rows.map((r) => r.id);
  const byReview = {};
  if (ids.length) {
    const q = await env.DB.prepare(
      'SELECT p.id, p.review_id, p.user_id, p.body, p.created_at, u.nickname, u.seq ' +
        'FROM replies p JOIN users u ON u.id=p.user_id ' +
        'WHERE p.review_id IN (' + ids.map(() => '?').join(',') + ') ORDER BY p.id ASC'
    ).bind(...ids).all();
    for (const p of q.results || []) {
      (byReview[p.review_id] = byReview[p.review_id] || []).push(p);
    }
  }
  for (const r of rows) r.replies = byReview[r.id] || [];
  let sum = 0;
  let cnt = 0;
  const distribution = { 1: 0, 2: 0, 3: 0, 4: 0, 5: 0 };
  for (const r of rows) {
    if (r.rating) {
      sum += r.rating;
      cnt++;
      distribution[r.rating] = (distribution[r.rating] || 0) + 1;
    }
  }
  return json({
    ok: true,
    teacher: t,
    average: cnt ? Math.round((sum / cnt) * 10) / 10 : null,
    rating_count: cnt,
    distribution,
    reviews: rows,
  });
}

async function createTeacher(req, env) {
  const u = await requireActive(req, env);
  const b = await body(req);
  const name = String(b.name || '').trim();
  const subject = String(b.subject || '').trim().slice(0, 20);
  if (name.length < 2 || name.length > 20) throw new HttpError(400, 'bad_name', '老师姓名 2-20 个字');
  if (/[<>\r\n]/.test(name)) throw new HttpError(400, 'bad_name', '姓名里有奇怪的字符');
  if (hasBadWord(name)) throw new HttpError(400, 'bad_word', '这个名字不太合适');

  await limit(env, 'teacher:' + u.id, 5, 86400);

  const dup = await env.DB.prepare('SELECT id FROM teachers WHERE name=?').bind(name).first();
  if (dup) throw new HttpError(409, 'duplicate', '已经有这位老师了');

  await env.DB.prepare("INSERT INTO teachers (name, subject, status, created_by, created_at) VALUES (?,?,'approved',?,?)")
    .bind(name, subject || '大物实验', u.id, Date.now()).run();
  return json({ ok: true, message: '已添加' });
}

async function saveReview(req, env) {
  const u = await requireActive(req, env);
  const b = await body(req);
  const teacherId = Number(b.teacher_id);
  const text = String(b.body || '').trim();
  const rating = Number(b.rating);
  if (!teacherId) throw new HttpError(400, 'bad_input', '缺少老师');
  if (!Number.isInteger(rating) || rating < 1 || rating > 5) throw new HttpError(400, 'bad_rating', '请先选 1-5 颗星');
  // 2.3.0 起允许只打分不写文字（body 为空），写了就按老规矩校验
  if (text) {
    if (text.length < 5) throw new HttpError(400, 'too_short', '再多写几个字吧（至少 5 个字）');
    if (text.length > 600) throw new HttpError(400, 'too_long', '评价最多 600 个字');
    if (hasBadWord(text)) throw new HttpError(400, 'bad_word', '里面有不太合适的词，改一下再发吧');
  }

  const t = await env.DB.prepare("SELECT id FROM teachers WHERE id=? AND status='approved'").bind(teacherId).first();
  if (!t) throw new HttpError(404, 'not_found', '没有这位老师');

  await limit(env, 'revcd:' + u.id, 1, 45);
  await limit(env, 'review:' + u.id, 20, 86400);

  const now = Date.now();
  await env.DB.prepare(
    'INSERT INTO reviews (teacher_id, user_id, rating, body, status, created_at, updated_at) VALUES (?,?,?,?,?,?,?) ' +
      "ON CONFLICT(teacher_id,user_id) DO UPDATE SET rating=excluded.rating, body=excluded.body, status='approved', updated_at=excluded.updated_at"
  ).bind(teacherId, u.id, rating, text, 'approved', now, now).run();

  return json({ ok: true, message: '已发布' });
}

async function removeReview(req, env, id) {
  const u = await currentUser(req, env);
  if (!u) throw new HttpError(401, 'unauthorized', '请先登录');
  const row = await env.DB.prepare('SELECT user_id FROM reviews WHERE id=?').bind(id).first();
  if (!row) throw new HttpError(404, 'not_found', '没有这条评价');
  if (row.user_id !== u.id && !u.is_admin) throw new HttpError(403, 'forbidden', '只能删自己的评价');
  await env.DB.prepare('DELETE FROM reviews WHERE id=?').bind(id).run();
  await audit(env, 'user:' + u.id, 'delete_review', 'reviews', String(id));
  return json({ ok: true });
}

async function createReply(req, env) {
  const u = await currentUser(req, env);
  if (!u) throw new HttpError(401, 'unauthorized', '请先登录再回复');
  if (statusOf(u) === 'banned') throw new HttpError(403, 'banned', '你的账号已被限制');
  const b = await body(req);
  const reviewId = Number(b.review_id);
  const text = String(b.body || '').trim();
  if (!reviewId) throw new HttpError(400, 'bad_input', '缺少评价');
  if (!text) throw new HttpError(400, 'too_short', '写几个字吧');
  if (text.length > 300) throw new HttpError(400, 'too_long', '回复最多 300 字');
  if (hasBadWord(text)) throw new HttpError(400, 'bad_word', '里面有不太合适的词，改一下再发吧');
  const r = await env.DB.prepare('SELECT id FROM reviews WHERE id=?').bind(reviewId).first();
  if (!r) throw new HttpError(404, 'not_found', '评价不存在');
  await limit(env, 'reply:' + u.id, 20, 600);
  await env.DB.prepare('INSERT INTO replies (review_id, user_id, body, status, created_at) VALUES (?,?,?,?,?)')
    .bind(reviewId, u.id, text, 'approved', Date.now()).run();
  return json({ ok: true });
}

async function removeReply(req, env, id) {
  const u = await currentUser(req, env);
  if (!u) throw new HttpError(401, 'unauthorized', '请先登录');
  const row = await env.DB.prepare('SELECT user_id FROM replies WHERE id=?').bind(id).first();
  if (!row) throw new HttpError(404, 'not_found', '回复不存在');
  if (row.user_id !== u.id && !u.is_admin) throw new HttpError(403, 'forbidden', '只能删自己的回复');
  await env.DB.prepare('DELETE FROM replies WHERE id=?').bind(id).run();
  return json({ ok: true });
}

// 「我的」页右上角小红点用：待处理反馈 + 待处理举报（管理员）；普通用户恒 0。
// 消息未读数不在这算——那个走客户端 last_seen，见 listNotifications。
async function badgeCounts(req, env) {
  const u = await requireActive(req, env);
  if (!u.is_admin) return json({ ok: true, feedback: 0, reports: 0 });
  const [fb, rp] = await Promise.all([
    env.DB.prepare("SELECT COUNT(*) AS n FROM feedback WHERE status='open'").first(),
    env.DB.prepare("SELECT COUNT(*) AS n FROM reports WHERE status='open'").first(),
  ]);
  return json({ ok: true, feedback: fb.n || 0, reports: rp.n || 0 });
}

// 我收到的回复（老师评价 + 课程评价合并，按时间倒序）。已读进度存客户端本地，
// 服务端不记已读状态——省一张表，换设备重新数一遍也无妨。
async function listNotifications(req, env) {
  const u = await requireActive(req, env);
  await ensureLikeTables(env);
  await ensureFeedbackReplyTable(env);
  const q =
    "SELECT 't' AS src, r.id, r.body, r.created_at AS created_at, rv.id AS review_id, rv.body AS review_body, " +
    'ru.nickname AS nickname, ru.seq AS seq, t.name AS tname, NULL AS cname ' +
    'FROM replies r JOIN reviews rv ON rv.id=r.review_id ' +
    'JOIN users ru ON ru.id=r.user_id JOIN teachers t ON t.id=rv.teacher_id ' +
    "WHERE rv.user_id=? AND r.user_id<>? AND r.status='approved' " +
    'UNION ALL ' +
    "SELECT 'c' AS src, r.id, r.body, r.created_at AS created_at, rv.id AS review_id, rv.body AS review_body, " +
    'ru.nickname AS nickname, ru.seq AS seq, NULL AS tname, c.name AS cname ' +
    'FROM course_replies r JOIN course_reviews rv ON rv.id=r.review_id ' +
    'JOIN users ru ON ru.id=r.user_id JOIN courses c ON c.id=rv.course_id ' +
    "WHERE rv.user_id=? AND r.user_id<>? AND r.status='approved' " +
    'UNION ALL ' +
    "SELECT 'lt' AS src, NULL AS id, NULL AS body, COALESCE(f.first_at, l.created_at) AS created_at, rv.id AS review_id, rv.body AS review_body, " +
    'ru.nickname AS nickname, ru.seq AS seq, t.name AS tname, NULL AS cname ' +
    'FROM review_likes l JOIN reviews rv ON rv.id=l.review_id ' +
    'JOIN users ru ON ru.id=l.user_id JOIN teachers t ON t.id=rv.teacher_id ' +
    'LEFT JOIN review_likes_first f ON f.user_id=l.user_id AND f.review_id=l.review_id ' +
    'WHERE rv.user_id=? AND l.user_id<>? ' +
    'UNION ALL ' +
    "SELECT 'lc' AS src, NULL AS id, NULL AS body, COALESCE(f.first_at, l.created_at) AS created_at, rv.id AS review_id, rv.body AS review_body, " +
    'ru.nickname AS nickname, ru.seq AS seq, NULL AS tname, c.name AS cname ' +
    'FROM course_review_likes l JOIN course_reviews rv ON rv.id=l.review_id ' +
    'JOIN users ru ON ru.id=l.user_id JOIN courses c ON c.id=rv.course_id ' +
    'LEFT JOIN course_review_likes_first f ON f.user_id=l.user_id AND f.review_id=l.review_id ' +
    'WHERE rv.user_id=? AND l.user_id<>? ' +
    'UNION ALL ' +
    "SELECT 'fr' AS src, fr.id, fr.body, fr.created_at AS created_at, NULL AS review_id, fb.body AS review_body, " +
    "'哈威工具箱' AS nickname, 0 AS seq, NULL AS tname, NULL AS cname " +
    'FROM feedback_replies fr JOIN feedback fb ON fb.id=fr.feedback_id ' +
    'WHERE fb.user_id=? ' +
    'ORDER BY created_at DESC LIMIT 100';
  const rs = await env.DB.prepare(q)
    .bind(u.id, u.id, u.id, u.id, u.id, u.id, u.id, u.id, u.id)
    .all();
  const items = (rs.results || []).map((x) => ({
    src: x.src,
    reply_id: x.id,
    body: x.body,
    created_at: x.created_at,
    review_id: x.review_id,
    review_body: x.review_body,
    nickname: x.nickname,
    seq: x.seq,
    place: x.cname || x.tname || '',
  }));
  return json({ ok: true, items });
}

// 点赞表懒建：表在 D1 里不存在时首次用到自动补，之后每个隔离实例只跑一次。
// 免得要求管理员去 D1 控制台手动执行 SQL——那一步总要忘。
let likesReady = false;
async function ensureLikeTables(env) {
  if (likesReady) return;
  await env.DB.batch([
    env.DB.prepare(
      'CREATE TABLE IF NOT EXISTS review_likes (' +
        'user_id INTEGER NOT NULL, review_id INTEGER NOT NULL, created_at INTEGER NOT NULL, ' +
        'PRIMARY KEY (user_id, review_id))'
    ),
    env.DB.prepare(
      'CREATE TABLE IF NOT EXISTS course_review_likes (' +
        'user_id INTEGER NOT NULL, review_id INTEGER NOT NULL, created_at INTEGER NOT NULL, ' +
        'PRIMARY KEY (user_id, review_id))'
    ),
    // 「首次点赞」表：unlike 不删。通知时间取首次点赞，反复 toggle 不会把
    // 已读过的通知重新变成未读（created_at 刷新是老病根）
    env.DB.prepare(
      'CREATE TABLE IF NOT EXISTS review_likes_first (' +
        'user_id INTEGER NOT NULL, review_id INTEGER NOT NULL, first_at INTEGER NOT NULL, ' +
        'PRIMARY KEY (user_id, review_id))'
    ),
    env.DB.prepare(
      'CREATE TABLE IF NOT EXISTS course_review_likes_first (' +
        'user_id INTEGER NOT NULL, review_id INTEGER NOT NULL, first_at INTEGER NOT NULL, ' +
        'PRIMARY KEY (user_id, review_id))'
    ),
  ]);
  likesReady = true;
}

// 点赞/取消点赞（toggle）。再点一次就取消，计数现查现算不存冗余。
async function toggleLike(req, env, src, id) {
  await ensureLikeTables(env);
  const u = await requireActive(req, env);
  const table = src === 't' ? 'review_likes' : 'course_review_likes';
  const rvTable = src === 't' ? 'reviews' : 'course_reviews';
  const gone = await env.DB.prepare('DELETE FROM ' + table + ' WHERE user_id=? AND review_id=?')
    .bind(u.id, id)
    .run();
  if (gone.meta && gone.meta.changes > 0) {
    const c = await env.DB.prepare('SELECT COUNT(*) AS n FROM ' + table + ' WHERE review_id=?').bind(id).first();
    return json({ ok: true, liked: false, likes: c.n });
  }
  const rv = await env.DB.prepare(
    'SELECT id, user_id FROM ' + rvTable + " WHERE id=? AND status='approved'"
  ).bind(id).first();
  if (!rv) throw new HttpError(404, 'not_found', '评价不存在');
  // 允许给自己点赞（2.3.0 起）；通知聚合仍排除自己，自己赞自己不产生通知
  await limit(env, (src === 't' ? 'like:' : 'clike:') + u.id, 30, 600);
  const now = Date.now();
  await env.DB.prepare('INSERT INTO ' + table + ' (user_id, review_id, created_at) VALUES (?,?,?)')
    .bind(u.id, id, now)
    .run();
  // 首次点赞时间永久留档：unlike 不删，重新点赞 INSERT OR IGNORE 不覆盖
  await env.DB.prepare('INSERT OR IGNORE INTO ' + table + '_first (user_id, review_id, first_at) VALUES (?,?,?)')
    .bind(u.id, id, now)
    .run();
  const c = await env.DB.prepare('SELECT COUNT(*) AS n FROM ' + table + ' WHERE review_id=?').bind(id).first();
  return json({ ok: true, liked: true, likes: c.n });
}

async function adminBootstrap(req, env) {
  const token = req.headers.get('x-admin-token') || '';
  if (!safeEqual(token, env.ADMIN_TOKEN)) throw new HttpError(401, 'unauthorized', '管理口令不对');
  const b = await body(req);
  const nickname = cleanNickname(b.nickname);
  const password = String(b.password || '');
  if (password.length < 8) throw new HttpError(400, 'weak_password', '密码至少 8 位');
  const sidHash = await hmacHex('nick:' + nickname, env.SID_PEPPER);
  const salt = randomB64(16);
  const pwHash = await pbkdf2(password, salt);
  const exist = await env.DB.prepare('SELECT id FROM users WHERE sid_hash=?').bind(sidHash).first();
  if (exist) {
    await env.DB.prepare("UPDATE users SET pw_hash=?, pw_salt=?, is_admin=1, status='active' WHERE id=?")
      .bind(pwHash, salt, exist.id).run();
    return json({ ok: true, id: exist.id, updated: true });
  }
  const r = await env.DB.prepare(
    'INSERT INTO users (sid_hash, sid_tail, email_hash, email_enc, nickname, realname_enc, pw_hash, pw_salt, status, is_admin, created_at) ' +
      'VALUES (?,?,?,?,?,?,?,?,?,?,?)'
  ).bind(sidHash, nickname.slice(-2), 'na:' + sidHash, '', nickname, null, pwHash, salt, 'active', 1, Date.now()).run();
  return json({ ok: true, id: r.meta.last_row_id, created: true });
}

async function deleteTeacher(req, env, id) {
  const u = await currentUser(req, env);
  if (!u || !u.is_admin) throw new HttpError(403, 'forbidden', '只有管理员能删老师');
  const t = await env.DB.prepare('SELECT id, name FROM teachers WHERE id=?').bind(id).first();
  if (!t) throw new HttpError(404, 'not_found', '没有这位老师');
  await env.DB.prepare('DELETE FROM replies WHERE review_id IN (SELECT id FROM reviews WHERE teacher_id=?)').bind(id).run();
  await env.DB.prepare('DELETE FROM reviews WHERE teacher_id=?').bind(id).run();
  await env.DB.prepare('DELETE FROM teachers WHERE id=?').bind(id).run();
  await audit(env, 'admin:' + u.id, 'delete_teacher', 'teachers', String(id) + ':' + t.name);
  return json({ ok: true, name: t.name });
}

/* 合并重复老师：把 src 的评价/回复/点赞全部并入 id（保留方），src 标记 merged 不再出现在列表。
   同一人在两边都评过：文字并成一条（〔合并自重复条目〕分隔），评分保留保留方的、缺了用被并方的。
   2.4.0 新增。 */
async function mergeTeacher(req, env, id) {
  const u = await currentUser(req, env);
  if (!u || !u.is_admin) throw new HttpError(403, 'forbidden', '只有管理员能合并老师');
  const b = await body(req);
  const src = Number(b.absorb_id || 0);
  if (!src || src === id) throw new HttpError(400, 'bad_request', 'absorb_id 不能为空，也不能等于保留方');
  const tgt = await env.DB.prepare("SELECT id, name FROM teachers WHERE id=? AND status='approved'").bind(id).first();
  if (!tgt) throw new HttpError(404, 'not_found', '保留的老师不存在或不是已上架状态');
  const srcT = await env.DB.prepare('SELECT id, name, status FROM teachers WHERE id=?').bind(src).first();
  if (!srcT) throw new HttpError(404, 'not_found', '要合并的老师不存在');
  if (srcT.status !== 'approved') {
    throw new HttpError(400, 'bad_request', '要合并的老师必须是已上架状态（当前：' + srcT.status + '）');
  }

  const now = Date.now();
  // 1) 冲突用户（两边都评过）：源条目文字并进目标条目，评分 COALESCE
  const r1 = await env.DB.prepare(
    'UPDATE reviews SET ' +
      "body = body || char(10) || char(10) || '〔合并自重复条目〕' || char(10) || " +
      '(SELECT r2.body FROM reviews r2 WHERE r2.teacher_id=? AND r2.user_id=reviews.user_id), ' +
      'rating = COALESCE(rating, (SELECT r2.rating FROM reviews r2 WHERE r2.teacher_id=? AND r2.user_id=reviews.user_id)), ' +
      'updated_at = ? ' +
      'WHERE teacher_id=? AND user_id IN (SELECT user_id FROM reviews WHERE teacher_id=?)'
  ).bind(src, src, now, id, src).run();
  const merged = r1.meta.changes || 0;
  // 2) 将被删除的源条目下的回复挪到目标条目（按评价作者对应；reply 不动 user_id，作者不变）
  await env.DB.prepare(
    'UPDATE replies SET review_id = (' +
      'SELECT t2.id FROM reviews t2 WHERE t2.teacher_id=? AND ' +
      't2.user_id = (SELECT s.user_id FROM reviews s WHERE s.id = replies.review_id)) ' +
      'WHERE review_id IN (SELECT id FROM reviews WHERE teacher_id=? AND ' +
      'user_id IN (SELECT user_id FROM reviews WHERE teacher_id=?))'
  ).bind(id, src, id).run();
  // 3) 删冲突源条目（引用它们的 reports 随 CASCADE 清掉）
  await env.DB.prepare(
    'DELETE FROM reviews WHERE teacher_id=? AND user_id IN (SELECT user_id FROM reviews WHERE teacher_id=?)'
  ).bind(src, id).run();
  // 4) 其余条目整行搬过去（id 不变，回复/点赞/举报自动跟着走，不会撞 UNIQUE）
  const r2 = await env.DB.prepare('UPDATE reviews SET teacher_id=? WHERE teacher_id=?').bind(id, src).run();
  const moved = r2.meta.changes || 0;
  // 5) 标记 merged（建库时预留的字段），列表只查 approved 所以自动消失
  await env.DB.prepare("UPDATE teachers SET status='merged', merged_into=? WHERE id=?").bind(id, src).run();
  await audit(env, 'admin:' + u.id, 'merge_teacher', 'teachers',
    src + '(' + srcT.name + ') -> ' + id + '(' + tgt.name + ') merged=' + merged + ' moved=' + moved);
  return json({ ok: true, merged, moved, kept: tgt.name });
}

/* ------------------------------ 课程评价 ------------------------------ */

async function listCourses(env, sort) {
  const order =
    sort === 'count'
      ? 'n DESC, (avg_rating IS NULL) ASC, avg_rating DESC, c.id ASC'
      : sort === 'new'
        ? "COALESCE(MAX(CASE WHEN r.status='approved' THEN r.updated_at END), c.created_at) DESC, c.id ASC"
        : '(avg_rating IS NULL) ASC, avg_rating DESC, n DESC, c.id ASC';
  const rs = await env.DB.prepare(
    'SELECT c.id, c.name, c.hours, c.score_parts, c.majors, c.created_at, c.created_by, ' +
      "SUM(CASE WHEN r.status='approved' THEN 1 ELSE 0 END) AS n, " +
      "AVG(CASE WHEN r.status='approved' THEN r.rating END) AS avg_rating, " +
      "MAX(CASE WHEN r.status='approved' THEN r.updated_at END) AS last_at " +
      'FROM courses c LEFT JOIN course_reviews r ON r.course_id=c.id ' +
      "WHERE c.status='approved' GROUP BY c.id ORDER BY " + order
  ).all();
  const courses = (rs.results || []).map((c) => ({
    id: c.id,
    name: c.name,
    hours: c.hours,
    score_parts: c.score_parts,
    majors: c.majors,
    n: c.n || 0,
    avg: c.avg_rating == null ? null : Math.round(c.avg_rating * 10) / 10,
    last_at: c.last_at || c.created_at || null, // 决定 #3：无评价回落创建时间
      created_by: c.created_by,
  }));
  return json({ ok: true, courses });
}

async function importCourses(req, env) {
  const u = await currentUser(req, env);
  if (!u || !u.is_admin) throw new HttpError(403, 'forbidden', '只有管理员能批量导入');
  const b = await body(req);
  const lines = String(b.text || '')
    .split(/\r?\n/)
    .map((s) => s.trim())
    .filter(Boolean);
  if (!lines.length) throw new HttpError(400, 'empty', '没有可导入的内容');
  if (lines.length > 300) throw new HttpError(400, 'too_many', '一次最多 300 门，分几次导');
  const created = [];
  const skipped = [];
  const invalid = [];
  const seen = {};
  for (const name of lines) {
    if (name.length < 2 || name.length > 40 || /[<>\r\n]/.test(name) || hasBadWord(name)) {
      invalid.push(name);
      continue;
    }
    if (seen[name]) { skipped.push(name); continue; }
    seen[name] = 1;
    const dup = await env.DB.prepare('SELECT id FROM courses WHERE name=?').bind(name).first();
    if (dup) { skipped.push(name); continue; }
    await env.DB.prepare(
      "INSERT INTO courses (name, hours, score_parts, majors, status, created_by, created_at) VALUES (?,NULL,NULL,NULL,'approved',?,?)"
    ).bind(name, u.id, Date.now()).run();
    created.push(name);
  }
  await audit(env, 'admin:' + u.id, 'import_courses', 'courses', 'created=' + created.length + ' skipped=' + skipped.length);
  return json({
    ok: true,
    created: created.length,
    skipped: skipped.length,
    invalid: invalid.length,
    created_names: created.slice(0, 100),
    skipped_names: skipped.slice(0, 100),
    invalid_names: invalid.slice(0, 100),
  });
}
async function updateCourse(req, env, id) {
  const u = await requireActive(req, env);
  const c = await env.DB.prepare(
    'SELECT id, name, hours, score_parts, majors, created_by FROM courses WHERE id=?'
  ).bind(id).first();
  if (!c) throw new HttpError(404, 'not_found', '没有这门课程');
  if (!u.is_admin && c.created_by !== u.id) {
    throw new HttpError(403, 'forbidden', '只有添加者或管理员能改这门课');
  }
  const b = await body(req);
  let name = c.name;
  let hours = c.hours;
  let scoreParts = c.score_parts;
  let majors = c.majors;
  if (b.name !== undefined) {
    name = String(b.name || '').trim();
    if (name.length < 2 || name.length > 40) throw new HttpError(400, 'bad_name', '课程名 2-40 个字');
    if (/[<>\r\n]/.test(name)) throw new HttpError(400, 'bad_name', '课程名里有奇怪的字符');
    if (hasBadWord(name)) throw new HttpError(400, 'bad_word', '这个名字不太合适');
    if (name !== c.name) {
      const dup = await env.DB.prepare('SELECT id FROM courses WHERE name=? AND id<>?').bind(name, id).first();
      if (dup) throw new HttpError(409, 'duplicate', '已有同名课程；若确实是不同专业的两门同名课，请把专业写进课程名，例如「大学物理（机械）」');
    }
  }
  if (b.hours !== undefined) {
    if (b.hours === null || String(b.hours).trim() === '') {
      hours = null;
    } else {
      hours = Number(b.hours);
      if (!Number.isInteger(hours) || hours < 1 || hours > 300) throw new HttpError(400, 'bad_hours', '课时填 1-300 的整数');
    }
  }
  if (b.score_parts !== undefined) {
    scoreParts = String(b.score_parts || '').trim();
    if (scoreParts.length > 60) throw new HttpError(400, 'bad_parts', '分数构成最多 60 个字');
    if (/[<>\r\n]/.test(scoreParts)) throw new HttpError(400, 'bad_input', '填写内容里有奇怪的字符');
    scoreParts = scoreParts || null;
  }
  if (b.majors !== undefined) {
    majors = String(b.majors || '').trim();
    if (majors.length > 60) throw new HttpError(400, 'bad_majors', '适用专业最多 60 个字');
    if (/[<>\r\n]/.test(majors)) throw new HttpError(400, 'bad_input', '填写内容里有奇怪的字符');
    majors = majors || null;
  }
  await env.DB.prepare('UPDATE courses SET name=?, hours=?, score_parts=?, majors=? WHERE id=?')
    .bind(name, hours, scoreParts, majors, id)
    .run();
  await audit(env, 'user:' + u.id, 'update_course', 'courses', String(id) + ':' + name);
  return json({ ok: true, course: { id, name, hours, score_parts: scoreParts, majors } });
}
async function courseDetail(req, env, id) {
  const c = await env.DB.prepare(
    "SELECT id, name, hours, score_parts, majors, created_by, created_at FROM courses WHERE id=? AND status='approved'"
  )
    .bind(id)
    .first();
  if (!c) throw new HttpError(404, 'not_found', '没有这门课程');
  await ensureLikeTables(env);
  const me = await currentUser(req, env);
  const rs = await env.DB.prepare(
    'SELECT r.id, r.body, r.rating, r.created_at, r.updated_at, r.user_id, u.nickname, u.seq, ' +
      '(SELECT COUNT(*) FROM course_review_likes l WHERE l.review_id=r.id) AS likes, ' +
      'EXISTS(SELECT 1 FROM course_review_likes l2 WHERE l2.review_id=r.id AND l2.user_id=?) AS liked ' +
      'FROM course_reviews r JOIN users u ON u.id=r.user_id ' +
      "WHERE r.course_id=? AND r.status='approved' " +
      "ORDER BY (r.body='') ASC, likes DESC, r.updated_at DESC LIMIT 200"
  )
    .bind(me ? me.id : 0, id)
    .all();
  const rows = rs.results || [];
  const ids = rows.map((r) => r.id);
  const byReview = {};
  if (ids.length) {
    const q = await env.DB.prepare(
      'SELECT p.id, p.review_id, p.user_id, p.body, p.created_at, u.nickname, u.seq ' +
        'FROM course_replies p JOIN users u ON u.id=p.user_id ' +
        'WHERE p.review_id IN (' +
        ids.map(() => '?').join(',') +
        ') ORDER BY p.id ASC'
    )
      .bind(...ids)
      .all();
    for (const p of q.results || []) {
      (byReview[p.review_id] = byReview[p.review_id] || []).push(p);
    }
  }
  for (const r of rows) r.replies = byReview[r.id] || [];
  let sum = 0;
  let cnt = 0;
  const distribution = { 1: 0, 2: 0, 3: 0, 4: 0, 5: 0 };
  for (const r of rows) {
    if (r.rating) {
      sum += r.rating;
      cnt++;
      distribution[r.rating] = (distribution[r.rating] || 0) + 1;
    }
  }
  return json({
    ok: true,
    course: c,
    average: cnt ? Math.round((sum / cnt) * 10) / 10 : null,
    rating_count: cnt,
    distribution,
    reviews: rows,
  });
}

async function createCourse(req, env) {
  const u = await requireActive(req, env);
  const b = await body(req);
  const name = String(b.name || '').trim();
  const scoreParts = String(b.score_parts || '').trim();
  const majors = String(b.majors || '').trim();

  if (name.length < 2 || name.length > 40) throw new HttpError(400, 'bad_name', '课程名 2-40 个字');
  if (/[<>\r\n]/.test(name)) throw new HttpError(400, 'bad_name', '课程名里有奇怪的字符');
  if (hasBadWord(name)) throw new HttpError(400, 'bad_word', '这个名字不太合适');

  let hours = null;
  const rawHours = b.hours;
  if (rawHours !== undefined && rawHours !== null && String(rawHours).trim() !== '') {
    hours = Number(rawHours);
    if (!Number.isInteger(hours) || hours < 1 || hours > 300) {
      throw new HttpError(400, 'bad_hours', '课时填 1-300 的整数');
    }
  }
  if (scoreParts.length > 60) throw new HttpError(400, 'bad_parts', '分数构成最多 60 个字');
  if (majors.length > 60) throw new HttpError(400, 'bad_majors', '适用专业最多 60 个字');
  if (/[<>\r\n]/.test(scoreParts) || /[<>\r\n]/.test(majors)) {
    throw new HttpError(400, 'bad_input', '填写内容里有奇怪的字符');
  }

  await limit(env, 'course:' + u.id, 5, 86400);

  const dup = await env.DB.prepare('SELECT id FROM courses WHERE name=?').bind(name).first();
  if (dup) throw new HttpError(409, 'duplicate', COURSE_DUP_MSG);

  try {
    await env.DB.prepare(
      "INSERT INTO courses (name, hours, score_parts, majors, status, created_by, created_at) VALUES (?,?,?,?,'approved',?,?)"
    )
      .bind(name, hours, scoreParts || null, majors || null, u.id, Date.now())
      .run();
  } catch (e) {
    // 并发下唯一索引兜底，仍然给同一句 409
    if (String((e && e.message) || '').toUpperCase().includes('UNIQUE')) {
      throw new HttpError(409, 'duplicate', COURSE_DUP_MSG);
    }
    throw e;
  }
  return json({ ok: true, message: '已添加' });
}

async function saveCourseReview(req, env) {
  const u = await requireActive(req, env);
  const b = await body(req);
  const courseId = Number(b.course_id);
  const text = String(b.body || '').trim();
  const rating = Number(b.rating);
  if (!courseId) throw new HttpError(400, 'bad_input', '缺少课程');
  if (!Number.isInteger(rating) || rating < 1 || rating > 5) throw new HttpError(400, 'bad_rating', '请先选 1-5 颗星');
  // 2.3.0 起允许只打分不写文字（body 为空），写了就按老规矩校验
  if (text) {
    if (text.length < 5) throw new HttpError(400, 'too_short', '再多写几个字吧（至少 5 个字）');
    if (text.length > 600) throw new HttpError(400, 'too_long', '评价最多 600 个字');
    if (hasBadWord(text)) throw new HttpError(400, 'bad_word', '里面有不太合适的词，改一下再发吧');
  }

  const c = await env.DB.prepare("SELECT id FROM courses WHERE id=? AND status='approved'").bind(courseId).first();
  if (!c) throw new HttpError(404, 'not_found', '没有这门课程');

  await limit(env, 'crevcd:' + u.id, 1, 45);
  await limit(env, 'creview:' + u.id, 20, 86400);

  const now = Date.now();
  await env.DB.prepare(
    'INSERT INTO course_reviews (course_id, user_id, rating, body, status, created_at, updated_at) VALUES (?,?,?,?,?,?,?) ' +
      "ON CONFLICT(course_id,user_id) DO UPDATE SET rating=excluded.rating, body=excluded.body, status='approved', updated_at=excluded.updated_at"
  )
    .bind(courseId, u.id, rating, text, 'approved', now, now)
    .run();

  return json({ ok: true, message: '已发布' });
}

async function removeCourseReview(req, env, id) {
  const u = await currentUser(req, env);
  if (!u) throw new HttpError(401, 'unauthorized', '请先登录');
  const row = await env.DB.prepare('SELECT user_id FROM course_reviews WHERE id=?').bind(id).first();
  if (!row) throw new HttpError(404, 'not_found', '没有这条评价');
  if (row.user_id !== u.id && !u.is_admin) throw new HttpError(403, 'forbidden', '只能删自己的评价');
  await env.DB.prepare('DELETE FROM course_replies WHERE review_id=?').bind(id).run();
  await env.DB.prepare('DELETE FROM course_reviews WHERE id=?').bind(id).run();
  await audit(env, 'user:' + u.id, 'delete_course_review', 'course_reviews', String(id));
  return json({ ok: true });
}

async function createCourseReply(req, env) {
  const u = await currentUser(req, env);
  if (!u) throw new HttpError(401, 'unauthorized', '请先登录再回复');
  if (statusOf(u) === 'banned') throw new HttpError(403, 'banned', '你的账号已被限制');
  const b = await body(req);
  const reviewId = Number(b.review_id);
  const text = String(b.body || '').trim();
  if (!reviewId) throw new HttpError(400, 'bad_input', '缺少评价');
  if (!text) throw new HttpError(400, 'too_short', '写几个字吧');
  if (text.length > 300) throw new HttpError(400, 'too_long', '回复最多 300 字');
  if (hasBadWord(text)) throw new HttpError(400, 'bad_word', '里面有不太合适的词，改一下再发吧');
  const r = await env.DB.prepare('SELECT id FROM course_reviews WHERE id=?').bind(reviewId).first();
  if (!r) throw new HttpError(404, 'not_found', '评价不存在');
  await limit(env, 'creply:' + u.id, 20, 600);
  await env.DB.prepare('INSERT INTO course_replies (review_id, user_id, body, status, created_at) VALUES (?,?,?,?,?)')
    .bind(reviewId, u.id, text, 'approved', Date.now())
    .run();
  return json({ ok: true });
}

async function removeCourseReply(req, env, id) {
  const u = await currentUser(req, env);
  if (!u) throw new HttpError(401, 'unauthorized', '请先登录');
  const row = await env.DB.prepare('SELECT user_id FROM course_replies WHERE id=?').bind(id).first();
  if (!row) throw new HttpError(404, 'not_found', '回复不存在');
  if (row.user_id !== u.id && !u.is_admin) throw new HttpError(403, 'forbidden', '只能删自己的回复');
  await env.DB.prepare('DELETE FROM course_replies WHERE id=?').bind(id).run();
  return json({ ok: true });
}

async function deleteCourse(req, env, id) {
  const u = await currentUser(req, env);
  if (!u || !u.is_admin) throw new HttpError(403, 'forbidden', '只有管理员能删课程');
  const c = await env.DB.prepare('SELECT id, name FROM courses WHERE id=?').bind(id).first();
  if (!c) throw new HttpError(404, 'not_found', '没有这门课程');
  // 决定 #4：不依赖外键 CASCADE，显式三步删
  await env.DB.prepare('DELETE FROM course_replies WHERE review_id IN (SELECT id FROM course_reviews WHERE course_id=?)')
    .bind(id)
    .run();
  await env.DB.prepare('DELETE FROM course_reviews WHERE course_id=?').bind(id).run();
  await env.DB.prepare('DELETE FROM courses WHERE id=?').bind(id).run();
  await audit(env, 'admin:' + u.id, 'delete_course', 'courses', String(id) + ':' + c.name);
  return json({ ok: true, name: c.name });
}

async function createFeedback(req, env) {
  const u = await currentUser(req, env);
  if (!u) throw new HttpError(401, 'unauthorized', '登录后才能反馈');
  const b = await body(req);
  const text = String(b.body || '').trim();
  if (!text) throw new HttpError(400, 'too_short', '写点内容吧');
  if (text.length > 500) throw new HttpError(400, 'too_long', '反馈最多 500 字');
  await limit(env, 'fb:' + u.id, 5, 3600);
  await env.DB.prepare('INSERT INTO feedback (user_id, body, status, created_at) VALUES (?,?,?,?)')
    .bind(u.id, text, 'open', Date.now()).run();
  return json({ ok: true, message: '收到了，谢谢你的反馈' });
}

async function listFeedback(req, env) {
  const u = await currentUser(req, env);
  if (!u || !u.is_admin) throw new HttpError(403, 'forbidden', '只有管理员能看反馈');
  await ensureFeedbackReplyTable(env);
  await ensureContributionTables(env);
  const rs = await env.DB.prepare(
    'SELECT f.id, f.body, f.status, f.created_at, f.scored, u.id AS user_id, u.nickname, u.seq ' +
      'FROM feedback f LEFT JOIN users u ON u.id=f.user_id ORDER BY f.id DESC LIMIT 200'
  ).all();
  const list = rs.results || [];
  const ids = list.map((x) => x.id);
  const byFb = {};
  if (ids.length) {
    const rr = await env.DB.prepare(
      'SELECT p.id, p.feedback_id, p.body, p.created_at, u.nickname, u.seq ' +
        'FROM feedback_replies p LEFT JOIN users u ON u.id=p.admin_id ' +
        'WHERE p.feedback_id IN (' + ids.map(() => '?').join(',') + ') ORDER BY p.id ASC'
    ).bind(...ids).all();
    for (const r of rr.results || []) {
      (byFb[r.feedback_id] = byFb[r.feedback_id] || []).push({
        id: r.id, body: r.body, created_at: r.created_at,
        nickname: r.nickname || '管理员', seq: r.seq,
      });
    }
  }
  for (const x of list) x.replies = byFb[x.id] || [];
  return json({ ok: true, feedback: list });
}

// 反馈回复表懒建（2.3.0）：管理员回复用户反馈，用户在消息中心看到
let fbReplyReady = false;
async function ensureFeedbackReplyTable(env) {
  if (fbReplyReady) return;
  await env.DB.prepare(
    'CREATE TABLE IF NOT EXISTS feedback_replies (' +
      'id INTEGER PRIMARY KEY AUTOINCREMENT, feedback_id INTEGER NOT NULL, admin_id INTEGER NOT NULL, ' +
      'body TEXT NOT NULL, created_at INTEGER NOT NULL)'
  ).run();
  fbReplyReady = true;
}

async function replyFeedback(req, env, id) {
  const u = await currentUser(req, env);
  if (!u || !u.is_admin) throw new HttpError(403, 'forbidden', '只有管理员能回复反馈');
  await ensureFeedbackReplyTable(env);
  const fb = await env.DB.prepare('SELECT id, user_id FROM feedback WHERE id=?').bind(id).first();
  if (!fb) throw new HttpError(404, 'not_found', '反馈不存在');
  const b = await body(req);
  const text = String(b.body || '').trim();
  if (!text) throw new HttpError(400, 'too_short', '写几个字吧');
  if (text.length > 500) throw new HttpError(400, 'too_long', '回复最多 500 字');
  await env.DB.prepare(
    'INSERT INTO feedback_replies (feedback_id, admin_id, body, created_at) VALUES (?,?,?,?)'
  ).bind(id, u.id, text, Date.now()).run();
  await env.DB.prepare("UPDATE feedback SET status='replied' WHERE id=?").bind(id).run();
  return json({ ok: true, message: '已回复' });
}

async function deleteFeedback(req, env, id) {
  const u = await currentUser(req, env);
  if (!u || !u.is_admin) throw new HttpError(403, 'forbidden', '只有管理员能删反馈');
  await ensureFeedbackReplyTable(env);
  await env.DB.prepare('DELETE FROM feedback_replies WHERE feedback_id=?').bind(id).run();
  await env.DB.prepare('DELETE FROM feedback WHERE id=?').bind(id).run();
  return json({ ok: true });
}

/* --------------------------- 用户数据同步 ---------------------------- */

// 数据同步的常量与校验规则（交接文档 6.3）
const DATA_KINDS = new Set(['exp', 'fav', 'ui']);
const DATA_VALUE_MAX = 64 * 1024;          // 单条 value ≤ 64 KB（UTF-8 字节）
const DATA_BATCH_MAX = 100;                // 单次 PUT ≤ 100 条
const DATA_USER_MAX = 2 * 1024 * 1024;     // 单用户总量 ≤ 2 MB（按字符数近似）
const DATA_KEY_RE = /^[A-Za-z0-9][A-Za-z0-9_.:-]{0,199}$/;

// GET /api/data?since=<ms> —— 拉取该用户 since 之后更新过的条目（含墓碑）
// since 缺省/非法按 0 处理，即首次同步拉全量
// 注意：这里用 currentUser 而不是 requireActive——pending 用户也要能同步
// 自己的实验数据，只拒绝未登录和封禁账号
async function dataPull(req, env, since) {
  const u = await currentUser(req, env);
  if (!u) throw new HttpError(401, 'unauthorized', '请先登录');
  if (statusOf(u) === 'banned') throw new HttpError(403, 'banned', '你的账号已被限制');
  await limit(env, 'data_get:' + u.id, 60, 60);
  let s = Number(since);
  if (!Number.isFinite(s) || s < 0) s = 0;
  const rs = await env.DB.prepare(
    'SELECT kind, key, value, rev, updated_at, deleted FROM user_data WHERE user_id=? AND updated_at>? ORDER BY updated_at ASC'
  ).bind(u.id, s).all();
  const items = (rs.results || []).map((r) => ({
    kind: r.kind, key: r.key, value: r.value,
    rev: r.rev, updated_at: r.updated_at, deleted: !!r.deleted,
  }));
  return json({ ok: true, server_time: Date.now(), items });
}

// PUT /api/data —— body {items:[{kind,key,value,rev,updated_at,deleted?}]}
// 逐条 LWW：updated_at 大者胜，相等比 rev；服务端更旧时接受客户端，否则跳过。
// 返回每条 key 的最终状态，客户端据此对齐（被拒绝的条目拿回服务端版本）。
async function dataPush(req, env) {
  const u = await currentUser(req, env);
  if (!u) throw new HttpError(401, 'unauthorized', '请先登录');
  if (statusOf(u) === 'banned') throw new HttpError(403, 'banned', '你的账号已被限制');
  await limit(env, 'data_put:' + u.id, 30, 60);
  const b = await body(req);
  const list = b.items;
  if (!Array.isArray(list) || list.length === 0) {
    throw new HttpError(400, 'bad_items', 'items 必须是非空数组');
  }
  if (list.length > DATA_BATCH_MAX) {
    throw new HttpError(400, 'too_many_items', '单次最多 ' + DATA_BATCH_MAX + ' 条');
  }
  // 先整体校验，任何一条不合法就整体拒绝（不静默丢弃）
  const norm = list.map((it, i) => {
    const kind = String(it && it.kind || '');
    const key = String(it && it.key || '');
    const value = String(it && it.value == null ? '' : it.value);
    const rev = Number(it && it.rev);
    const updated_at = Number(it && it.updated_at);
    if (!DATA_KINDS.has(kind)) throw new HttpError(400, 'bad_kind', '第 ' + (i + 1) + ' 条 kind 不合法');
    if (!DATA_KEY_RE.test(key)) throw new HttpError(400, 'bad_key', '第 ' + (i + 1) + ' 条 key 不合法');
    if (new TextEncoder().encode(value).length > DATA_VALUE_MAX) {
      throw new HttpError(413, 'value_too_large', '第 ' + (i + 1) + ' 条数据超过 64KB 上限');
    }
    if (!Number.isFinite(rev) || rev < 0) throw new HttpError(400, 'bad_rev', '第 ' + (i + 1) + ' 条 rev 不合法');
    if (!Number.isFinite(updated_at) || updated_at <= 0) {
      throw new HttpError(400, 'bad_time', '第 ' + (i + 1) + ' 条 updated_at 不合法');
    }
    return { kind, key, value, rev: Math.floor(rev), updated_at: Math.floor(updated_at), deleted: it.deleted ? 1 : 0 };
  });
  // 总量配额：近似按 value 字符数算，超出 2MB 拒绝
  const q = await env.DB.prepare('SELECT COALESCE(SUM(LENGTH(value)),0) AS total FROM user_data WHERE user_id=?')
    .bind(u.id).first();
  const incoming = norm.reduce((s, r) => s + r.value.length, 0);
  if ((q ? q.total : 0) + incoming > DATA_USER_MAX) {
    throw new HttpError(413, 'quota_exceeded', '你的同步数据总量超过 2MB 上限');
  }
  // LWW upsert：一条 SQL 同时完成"插入"与"服务端较旧才覆盖"
  const stmt = env.DB.prepare(
    'INSERT INTO user_data (user_id, kind, key, value, rev, updated_at, deleted) VALUES (?,?,?,?,?,?,?) ' +
    'ON CONFLICT(user_id, kind, key) DO UPDATE SET ' +
    'value=excluded.value, rev=excluded.rev, updated_at=excluded.updated_at, deleted=excluded.deleted ' +
    'WHERE excluded.updated_at > user_data.updated_at ' +
    '   OR (excluded.updated_at = user_data.updated_at AND excluded.rev > user_data.rev)'
  );
  for (const r of norm) {
    await stmt.bind(u.id, r.kind, r.key, r.value, r.rev, r.updated_at, r.deleted).run();
  }
  // 回读最终状态，客户端据此判断哪些条目被服务端版本拒绝
  const out = [];
  for (const r of norm) {
    const row = await env.DB.prepare(
      'SELECT value, rev, updated_at, deleted FROM user_data WHERE user_id=? AND kind=? AND key=?'
    ).bind(u.id, r.kind, r.key).first();
    out.push(row
      ? { kind: r.kind, key: r.key, value: row.value, rev: row.rev, updated_at: row.updated_at, deleted: !!row.deleted }
      : { kind: r.kind, key: r.key, value: r.value, rev: r.rev, updated_at: r.updated_at, deleted: !!r.deleted });
  }
  return json({ ok: true, server_time: Date.now(), items: out });
}

async function changePassword(req, env) {
  const u = await currentUser(req, env);
  if (!u) throw new HttpError(401, 'unauthorized', '请先登录');
  const b = await body(req);
  const oldPw = String(b.old || '');
  const newPw = String(b.new || '');
  if (newPw.length < 8) throw new HttpError(400, 'weak_password', '新密码至少 8 位');
  if ((await pbkdf2(oldPw, u.pw_salt)) !== u.pw_hash) throw new HttpError(400, 'bad_old', '原密码不对');
  const salt = randomB64(16);
  const pwHash = await pbkdf2(newPw, salt);
  await env.DB.prepare('UPDATE users SET pw_hash=?, pw_salt=? WHERE id=?').bind(pwHash, salt, u.id).run();
  await env.DB.prepare('DELETE FROM sessions WHERE user_id=?').bind(u.id).run();
  const token = await newSession(env, u.id);
  return json({ ok: true, token });
}

/**
 * 改昵称。昵称不只是展示名——登录时按 sid_hash = hmac('nick:'+昵称) 查人，
 * 所以改名必须同步重算 sid_hash 与 sid_tail；只改 nickname 会导致
 * 「用新昵称登不上、用旧昵称还能登」。
 */
async function updateProfile(req, env) {
  const u = await currentUser(req, env);
  if (!u) throw new HttpError(401, 'unauthorized', '请先登录');
  const b = await body(req);
  const nickname = cleanNickname(b.nickname);
  const sidHash = await hmacHex('nick:' + nickname, env.SID_PEPPER);
  if (nickname !== u.nickname) {
    const dup = await env.DB.prepare('SELECT id FROM users WHERE sid_hash=? OR nickname=?')
      .bind(sidHash, nickname).first();
    if (dup && dup.id !== u.id) throw new HttpError(409, 'nickname_taken', '这个昵称已经有人用了');
    await env.DB.prepare('UPDATE users SET nickname=?, sid_hash=?, sid_tail=? WHERE id=?')
      .bind(nickname, sidHash, nickname.slice(-2), u.id).run();
    await audit(env, 'user:' + u.id, 'rename', 'users', String(u.id));
  }
  return json({
    ok: true,
    user: { id: u.id, seq: u.seq, nickname, is_admin: u.is_admin || 0, status: statusOf(u) },
  });
}

async function resetPassword(req, env, id) {
  const u = await currentUser(req, env);
  if (!u || !u.is_admin) throw new HttpError(403, 'forbidden', '只有管理员能重置密码');
  const b = await body(req);
  const pw = String(b.password || '');
  if (pw.length < 8) throw new HttpError(400, 'weak_password', '新密码至少 8 位');
  const target = await env.DB.prepare('SELECT id, nickname FROM users WHERE id=?').bind(id).first();
  if (!target) throw new HttpError(404, 'not_found', '账号不存在');
  const salt = randomB64(16);
  const pwHash = await pbkdf2(pw, salt);
  await env.DB.prepare("UPDATE users SET pw_hash=?, pw_salt=?, status='active', ban_until=NULL, ban_reason=NULL WHERE id=?")
    .bind(pwHash, salt, id).run();
  await env.DB.prepare('DELETE FROM sessions WHERE user_id=?').bind(id).run();
  await audit(env, 'admin:' + u.id, 'reset_password', 'users', String(id) + ':' + target.nickname);
  return json({ ok: true });
}

async function listReports(req, env) {
  const u = await currentUser(req, env);
  if (!u || !u.is_admin) throw new HttpError(403, 'forbidden', '只有管理员能看举报');
  await ensureContributionTables(env);
  const rs = await env.DB.prepare(
    'SELECT rp.id, rp.reason, rp.created_at, rp.review_id, rp.scored, r.body AS review_body, t.name AS teacher_name, ' +
      'u2.id AS user_id, u2.nickname AS reporter ' +
      'FROM reports rp LEFT JOIN reviews r ON r.id=rp.review_id LEFT JOIN teachers t ON t.id=r.teacher_id ' +
      'LEFT JOIN users u2 ON u2.id=rp.user_id ' +
      "WHERE rp.status='open' ORDER BY rp.id DESC LIMIT 200"
  ).all();
  return json({ ok: true, reports: rs.results || [] });
}

async function deleteReport(req, env, id) {
  const u = await currentUser(req, env);
  if (!u || !u.is_admin) throw new HttpError(403, 'forbidden', '只有管理员能处理举报');
  await env.DB.prepare("UPDATE reports SET status='done' WHERE id=?").bind(id).run();
  return json({ ok: true });
}

async function listMembers(req, env) {
  const u = await currentUser(req, env);
  if (!u || !u.is_admin) throw new HttpError(403, 'forbidden', '只有管理员能看成员列表');
  const rs = await env.DB.prepare(
    'SELECT id, seq, nickname, status, is_admin, ban_until, created_at FROM users ORDER BY seq ASC, id ASC LIMIT 500'
  ).all();
  return json({ ok: true, users: rs.results || [] });
}

async function deleteMember(req, env, id) {
  const u = await currentUser(req, env);
  if (!u || !u.is_admin) throw new HttpError(403, 'forbidden', '只有管理员能删账号');
  if (id === u.id) throw new HttpError(400, 'self', '不能删自己');
  const target = await env.DB.prepare('SELECT id, nickname FROM users WHERE id=?').bind(id).first();
  if (!target) throw new HttpError(404, 'not_found', '这个账号不存在');
  // 关联行全部清干净，不留孤儿：他点过的赞、他收到的赞、课程评价、
  // user_data、反馈、举报，都跟着人走
  await env.DB.prepare('DELETE FROM replies WHERE user_id=?').bind(id).run();
  await env.DB.prepare('DELETE FROM review_likes WHERE review_id IN (SELECT id FROM reviews WHERE user_id=?)').bind(id).run();
  await env.DB.prepare('DELETE FROM review_likes_first WHERE review_id IN (SELECT id FROM reviews WHERE user_id=?)').bind(id).run();
  await env.DB.prepare('DELETE FROM reviews WHERE user_id=?').bind(id).run();
  await env.DB.prepare('DELETE FROM course_replies WHERE user_id=?').bind(id).run();
  await env.DB.prepare('DELETE FROM course_review_likes WHERE review_id IN (SELECT id FROM course_reviews WHERE user_id=?)').bind(id).run();
  await env.DB.prepare('DELETE FROM course_review_likes_first WHERE review_id IN (SELECT id FROM course_reviews WHERE user_id=?)').bind(id).run();
  await env.DB.prepare('DELETE FROM course_reviews WHERE user_id=?').bind(id).run();
  await env.DB.prepare('DELETE FROM review_likes WHERE user_id=?').bind(id).run();
  await env.DB.prepare('DELETE FROM review_likes_first WHERE user_id=?').bind(id).run();
  await env.DB.prepare('DELETE FROM course_review_likes WHERE user_id=?').bind(id).run();
  await env.DB.prepare('DELETE FROM course_review_likes_first WHERE user_id=?').bind(id).run();
  await env.DB.prepare('DELETE FROM user_data WHERE user_id=?').bind(id).run();
  await env.DB.prepare('DELETE FROM feedback_replies WHERE feedback_id IN (SELECT id FROM feedback WHERE user_id=?)').bind(id).run();
  await env.DB.prepare('DELETE FROM feedback_replies WHERE admin_id=?').bind(id).run();
  await env.DB.prepare('DELETE FROM feedback WHERE user_id=?').bind(id).run();
  await env.DB.prepare('DELETE FROM reports WHERE user_id=?').bind(id).run();
  await env.DB.prepare('DELETE FROM reports WHERE review_id IN (SELECT id FROM reviews WHERE user_id=?)').bind(id).run();
  await env.DB.prepare('DELETE FROM sessions WHERE user_id=?').bind(id).run();
  await env.DB.prepare('DELETE FROM users WHERE id=?').bind(id).run();
  await audit(env, 'admin:' + u.id, 'delete_user', 'users', String(id) + ':' + target.nickname);
  return json({ ok: true });
}

async function createReport(req, env) {
  const u = await requireActive(req, env);
  const b = await body(req);
  const reviewId = Number(b.review_id);
  const reason = String(b.reason || '').trim().slice(0, 200);
  if (!reviewId) throw new HttpError(400, 'bad_input', '缺少评价 id');
  await limit(env, 'report:' + u.id, 10, 86400);
  await env.DB.prepare('INSERT INTO reports (review_id, user_id, reason, status, created_at) VALUES (?,?,?,?,?)')
    .bind(reviewId, u.id, reason || null, 'open', Date.now()).run();
  return json({ ok: true, message: '已收到，管理员会处理' });
}

const BACKUP_TABLES = ['users', 'teachers', 'reviews', 'replies', 'reports', 'feedback', 'courses', 'course_reviews', 'course_replies', 'audit_log', 'sessions', 'rate_limits', 'email_codes', 'usage_days'];

function sqlLiteral(v) {
  if (v === null || v === undefined) return 'NULL';
  if (typeof v === 'number') return Number.isFinite(v) ? String(v) : 'NULL';
  if (typeof v === 'boolean') return v ? '1' : '0';
  return "'" + String(v).replace(/'/g, "''") + "'";
}

async function dumpDatabase(env) {
  const lines = ['-- teacher-rating D1 backup', '-- ' + new Date().toISOString(), 'PRAGMA foreign_keys=OFF;', 'BEGIN;'];
  const counts = {};
  for (const t of BACKUP_TABLES) {
    let rs;
    try { rs = await env.DB.prepare('SELECT * FROM ' + t).all(); } catch (e) { continue; }
    const rows = rs.results || [];
    counts[t] = rows.length;
    if (!rows.length) continue;
    lines.push('', '-- ' + t + ': ' + rows.length + ' rows');
    for (const r of rows) {
      const cols = Object.keys(r);
      lines.push('INSERT INTO ' + t + ' (' + cols.join(', ') + ') VALUES (' + cols.map((k) => sqlLiteral(r[k])).join(', ') + ');');
    }
  }
  lines.push('', 'COMMIT;');
  return { sql: lines.join('\n'), counts };
}
/* -------------------------------- 管理端 ------------------------------ */

async function adminRoute(req, env, p, m) {
  const token = req.headers.get('x-admin-token') || '';
  if (!safeEqual(token, env.ADMIN_TOKEN)) throw new HttpError(401, 'unauthorized', '管理口令不对');

  if (p === '/api/admin/overview' && m === 'GET') {
    const one = async (sql) => (await env.DB.prepare(sql).first()) || {};
    const a = await one("SELECT COUNT(*) AS n FROM reviews WHERE status='pending'");
    const b = await one("SELECT COUNT(*) AS n FROM teachers WHERE status='pending'");
    const c = await one("SELECT COUNT(*) AS n FROM users WHERE status='pending'");
    const d = await one("SELECT COUNT(*) AS n FROM reports WHERE status='open'");
    return json({ ok: true, pending_reviews: a.n || 0, pending_teachers: b.n || 0, pending_users: c.n || 0, open_reports: d.n || 0 });
  }

  if (p === '/api/admin/reviews' && m === 'GET') {
    const rs = await env.DB.prepare(
      'SELECT r.id, r.body, r.created_at, r.status, r.teacher_id, t.name AS teacher_name, ' +
        'u.id AS user_id, u.nickname, u.sid_tail, u.realname_enc ' +
        'FROM reviews r JOIN teachers t ON t.id=r.teacher_id JOIN users u ON u.id=r.user_id ' +
        "WHERE r.status=? ORDER BY r.id DESC LIMIT 200"
    ).bind(new URL(req.url).searchParams.get('status') || 'pending').all();
    const rows = await Promise.all((rs.results || []).map(async (r) => ({
      ...r,
      realname: r.realname_enc ? await safeDec(env, r.realname_enc) : null,
      realname_enc: undefined,
    })));
    return json({ ok: true, reviews: rows });
  }

  if (p === '/api/admin/review' && m === 'POST') {
    const b = await body(req);
    const id = Number(b.id);
    const action = String(b.action || '');
    if (!id) throw new HttpError(400, 'bad_input', '缺少 id');
    if (action === 'approve') {
      await env.DB.prepare("UPDATE reviews SET status='approved', updated_at=? WHERE id=?").bind(Date.now(), id).run();
    } else if (action === 'reject') {
      await env.DB.prepare("UPDATE reviews SET status='rejected' WHERE id=?").bind(id).run();
    } else if (action === 'delete') {
      await env.DB.prepare('DELETE FROM reviews WHERE id=?').bind(id).run();
    } else {
      throw new HttpError(400, 'bad_action', '未知操作');
    }
    await audit(env, 'admin', action + '_review', 'reviews', String(id));
    return json({ ok: true });
  }

  if (p === '/api/admin/teachers' && m === 'GET') {
    const rs = await env.DB.prepare(
      'SELECT id, name, subject, status, created_at FROM teachers WHERE status=? ORDER BY id DESC LIMIT 200'
    ).bind(new URL(req.url).searchParams.get('status') || 'pending').all();
    return json({ ok: true, teachers: rs.results || [] });
  }

  if (p === '/api/admin/teacher' && m === 'POST') {
    const b = await body(req);
    const id = Number(b.id);
    const action = String(b.action || '');
    if (!id) throw new HttpError(400, 'bad_input', '缺少 id');
    if (action === 'approve') {
      await env.DB.prepare("UPDATE teachers SET status='approved' WHERE id=?").bind(id).run();
    } else if (action === 'reject') {
      await env.DB.prepare("UPDATE teachers SET status='rejected' WHERE id=?").bind(id).run();
    } else {
      throw new HttpError(400, 'bad_action', '未知操作');
    }
    await audit(env, 'admin', action + '_teacher', 'teachers', String(id));
    return json({ ok: true });
  }

  if (p === '/api/admin/users' && m === 'GET') {
    const rs = await env.DB.prepare(
      'SELECT id, nickname, sid_tail, status, ban_until, ban_reason, realname_enc, created_at ' +
        'FROM users ORDER BY id DESC LIMIT 200'
    ).all();
    const rows = await Promise.all((rs.results || []).map(async (u) => ({
      ...u,
      realname: u.realname_enc ? await safeDec(env, u.realname_enc) : null,
      realname_enc: undefined,
    })));
    return json({ ok: true, users: rows });
  }

  if (p === '/api/admin/user' && m === 'POST') {
    const b = await body(req);
    const id = Number(b.id);
    const action = String(b.action || '');
    if (!id) throw new HttpError(400, 'bad_input', '缺少 id');
    if (action === 'activate') {
      await env.DB.prepare("UPDATE users SET status='active' WHERE id=?").bind(id).run();
    } else if (action === 'ban') {
      const days = Math.max(0, Math.min(3650, Number(b.days) || 0));
      const until = days > 0 ? Date.now() + days * 86400000 : null;
      await env.DB.prepare("UPDATE users SET status='banned', ban_until=?, ban_reason=? WHERE id=?")
        .bind(until, String(b.reason || '').slice(0, 100) || null, id).run();
    } else if (action === 'unban') {
      await env.DB.prepare("UPDATE users SET status='active', ban_until=NULL, ban_reason=NULL WHERE id=?").bind(id).run();
    } else {
      throw new HttpError(400, 'bad_action', '未知操作');
    }
    await audit(env, 'admin', action + '_user', 'users', String(id));
    return json({ ok: true });
  }

  if (p === '/api/admin/reports' && m === 'GET') {
    const rs = await env.DB.prepare(
      'SELECT rp.id, rp.reason, rp.created_at, rp.review_id, r.body AS review_body, t.name AS teacher_name ' +
        'FROM reports rp LEFT JOIN reviews r ON r.id=rp.review_id LEFT JOIN teachers t ON t.id=r.teacher_id ' +
        "WHERE rp.status='open' ORDER BY rp.id DESC LIMIT 200"
    ).all();
    return json({ ok: true, reports: rs.results || [] });
  }

  if (p === '/api/admin/backup' && m === 'GET') {
    const dump = await dumpDatabase(env);
    const stamp = new Date().toISOString().replace(/[:.]/g, '-').slice(0, 19);
    return new Response(dump.sql, {
      headers: {
        'content-type': 'text/plain; charset=utf-8',
        'cache-control': 'no-store',
        'content-disposition': 'attachment; filename="backup-' + stamp + '.sql"',
        'x-backup-counts': JSON.stringify(dump.counts),
      },
    });
  }
  throw new HttpError(404, 'not_found', '管理接口不存在');
}

/* -------------------------------- 工具 -------------------------------- */

const BAD_WORDS = [
  '傻逼', '沙比', '煞笔', '傻b', 'sb东西', '脑残', '智障', '弱智',
  '贱人', '婊子', '操你', '草泥马', '尼玛的', '死全家', '去死吧',
  '垃圾老师', '狗东西', '畜生', '杂种',
];

function hasBadWord(s) {
  const t = String(s || '').toLowerCase().replace(/\s+/g, '');
  return BAD_WORDS.some((w) => t.includes(w));
}

class HttpError extends Error {
  constructor(status, code, message) {
    super(message);
    this.status = status;
    this.code = code;
  }
}

/* ---------- 雨课堂图片代理：CDN 只校验 Referer/UA，无需会话 Cookie ---------- */

const IMG_UA = 'Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 '
  + '(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36';

async function imgProxy(url) {
  const raw = url.searchParams.get('u') || '';
  let target;
  try {
    target = new URL(raw);
  } catch (e) {
    return json({ error: 'bad_url' }, 400);
  }
  if (target.protocol !== 'https:' && target.protocol !== 'http:') {
    return json({ error: 'bad_protocol' }, 400);
  }
  // 只代理雨课堂/学堂在线系域名，防止被当开放代理用
  const host = target.hostname;
  if (!/(^|\.)yuketang\.cn$/i.test(host) && !/(^|\.)xuetangx\.com$/i.test(host)) {
    return json({ error: 'host_not_allowed' }, 400);
  }

  const cache = caches.default;
  const ckey = new Request('https://imgproxy.edge/' + target.toString());
  const hit = await cache.match(ckey);
  if (hit) return hit;

  let up;
  try {
    up = await fetch(target.toString(), {
      headers: {
        'user-agent': IMG_UA,
        accept: 'image/avif,image/webp,image/*,*/*;q=0.8',
        'accept-language': 'zh-CN,zh;q=0.9',
        referer: 'https://changjiang.yuketang.cn/',
      },
      redirect: 'follow',
    });
  } catch (e) {
    return json({ error: 'upstream_fail' }, 502);
  }
  if (!up.ok) {
    return json({ error: 'upstream_' + up.status }, 502);
  }
  const buf = await up.arrayBuffer();
  const res = new Response(buf, {
    headers: {
      'content-type': up.headers.get('content-type') || 'image/jpeg',
      'cache-control': 'public, max-age=86400',
    },
  });
  // 边缘缓存（题图不变，缓存一天）；put 失败不影响返回
  try { await cache.put(ckey, res.clone()); } catch (e) { /* ignore */ }
  return res;
}

function json(obj, status = 200) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' },
  });
}

function withCors(req, env, res) {
  const origin = req.headers.get('origin') || '';
  const allow = String(env.ALLOW_ORIGIN || '*').split(',').map((s) => s.trim()).filter(Boolean);
  const ok = allow.includes('*') || allow.includes(origin);
  const h = new Headers(res.headers);
  if (ok) h.set('access-control-allow-origin', allow.includes('*') ? '*' : origin);
  h.set('vary', 'Origin');
  h.set('access-control-allow-methods', 'GET,POST,PUT,PATCH,DELETE,OPTIONS');
  h.set('access-control-allow-headers', 'content-type,authorization,x-admin-token');
  h.set('access-control-max-age', '86400');
  return new Response(res.body, { status: res.status, headers: h });
}

/* ------------------------------ 使用统计 ----------------------------- */

// 「哪一天」按中国时区算（用户都在国内），不然 UTC 的日期到早上 8 点才换天，
// 今天活跃的人会被记到昨天。
function localDay(ts) {
  return new Date(ts + 8 * 3600 * 1000).toISOString().slice(0, 10);
}

// 每用户每天每平台一行，重复 ping 只加次数。表要手动在 D1 控制台建（见 README）。
async function statsPing(req, env) {
  const u = await requireActive(req, env);
  const b = await body(req).catch(() => ({}));
  const platform = b && b.platform === 'web' ? 'web' : 'app';
  const now = Date.now();
  await env.DB.prepare(
    'INSERT INTO usage_days (user_id, day, platform, first_at, last_at, hits) VALUES (?,?,?,?,?,1) ' +
    'ON CONFLICT(user_id, day, platform) DO UPDATE SET last_at=?, hits=hits+1'
  ).bind(u.id, localDay(now), platform, now, now, now).run();
  return json({ ok: true });
}

// 管理员看板：今日活跃、总用户、近 30 天每日活跃。
async function statsOverview(req, env) {
  const u = await requireActive(req, env);
  if (!u.is_admin) throw new HttpError(403, 'forbidden', '只有管理员能看数据');
  const now = Date.now();
  const today = localDay(now);
  const d30 = localDay(now - 30 * 86400000);
  const [platRows, usersRow, active30, days] = await Promise.all([
    env.DB.prepare('SELECT platform, COUNT(*) n FROM usage_days WHERE day=? GROUP BY platform')
      .bind(today).all(),
    env.DB.prepare('SELECT COUNT(*) total, SUM(CASE WHEN status=\'active\' THEN 1 ELSE 0 END) active FROM users')
      .first(),
    env.DB.prepare('SELECT COUNT(DISTINCT user_id) n FROM usage_days WHERE day>=?').bind(d30).first(),
    env.DB.prepare('SELECT day, COUNT(DISTINCT user_id) n FROM usage_days WHERE day>=? GROUP BY day ORDER BY day ASC')
      .bind(d30).all(),
  ]);
  const plat = {};
  for (const r of platRows.results || []) plat[r.platform] = r.n;
  return json({
    ok: true,
    today: { app: plat.app || 0, web: plat.web || 0, all: (plat.app || 0) + (plat.web || 0) },
    users: {
      total: usersRow ? usersRow.total || 0 : 0,
      active: usersRow ? usersRow.active || 0 : 0,
    },
    active30: active30 ? active30.n || 0 : 0,
    days: (days.results || []).map((r) => ({ day: r.day, dau: r.n })),
  });
}

async function body(req) {
  try {
    return await req.json();
  } catch {
    throw new HttpError(400, 'bad_json', '请求格式不对');
  }
}

function clientIp(req) {
  return req.headers.get('cf-connecting-ip') || req.headers.get('x-forwarded-for') || 'unknown';
}

function bearer(req) {
  const h = req.headers.get('authorization') || '';
  return h.startsWith('Bearer ') ? h.slice(7).trim() : '';
}

function statusOf(u) {
  if (u.status === 'banned' && u.ban_until && u.ban_until <= Date.now()) return 'active';
  return u.status;
}

async function currentUser(req, env) {
  const token = bearer(req);
  if (!token) return null;
  const row = await env.DB.prepare(
    'SELECT u.* FROM sessions s JOIN users u ON u.id=s.user_id WHERE s.token_hash=? AND s.expires_at>?'
  ).bind(await sha256hex(token), Date.now()).first();
  return row || null;
}

async function requireActive(req, env) {
  const u = await currentUser(req, env);
  if (!u) throw new HttpError(401, 'unauthorized', '请先登录');
  const st = statusOf(u);
  if (st === 'banned') throw new HttpError(403, 'banned', '你的账号已被限制');
  if (st !== 'active') throw new HttpError(403, 'pending', '账号还在等待管理员审核，通过后就能评价了');
  return u;
}

async function newSession(env, userId) {
  const token = randomB64(32);
  const now = Date.now();
  await env.DB.prepare('INSERT INTO sessions (token_hash, user_id, expires_at, created_at) VALUES (?,?,?,?)')
    .bind(await sha256hex(token), userId, now + SESSION_TTL_MS, now).run();
  await env.DB.prepare('DELETE FROM sessions WHERE expires_at < ?').bind(now).run();
  return token;
}

async function limit(env, key, max, windowSec) {
  const now = Date.now();
  const w = Math.floor(now / (windowSec * 1000)) * windowSec;
  await env.DB.prepare(
    'INSERT INTO rate_limits (k, window_start, cnt) VALUES (?,?,1) ON CONFLICT(k,window_start) DO UPDATE SET cnt=cnt+1'
  ).bind(key, w).run();
  const row = await env.DB.prepare('SELECT cnt FROM rate_limits WHERE k=? AND window_start=?').bind(key, w).first();
  if (row && row.cnt > max) throw new HttpError(429, 'rate_limited', '操作太频繁，歇一会儿再试');
}

async function audit(env, actor, action, target, detail) {
  try {
    await env.DB.prepare('INSERT INTO audit_log (actor, action, target, detail, created_at) VALUES (?,?,?,?,?)')
      .bind(actor, action, target, detail, Date.now()).run();
  } catch (e) {
    console.error('audit failed', e);
  }
}

function cleanNickname(v) {
  const s = String(v || '').trim().replace(/\s+/g, ' ');
  if (s.length < 2 || s.length > 16) throw new HttpError(400, 'bad_nickname', '昵称 2-16 个字');
  if (/[<>\r\n]/.test(s)) throw new HttpError(400, 'bad_nickname', '昵称里有奇怪的字符');
  return s;
}

function randomDigits(n) {
  const a = crypto.getRandomValues(new Uint8Array(n));
  let s = '';
  for (let i = 0; i < n; i++) s += String(a[i] % 10);
  return s;
}

function randomB64(n) {
  return b64enc(crypto.getRandomValues(new Uint8Array(n)));
}

function b64enc(buf) {
  const a = new Uint8Array(buf);
  let s = '';
  for (let i = 0; i < a.length; i++) s += String.fromCharCode(a[i]);
  return btoa(s);
}

function b64dec(str) {
  const s = atob(str);
  const a = new Uint8Array(s.length);
  for (let i = 0; i < s.length; i++) a[i] = s.charCodeAt(i);
  return a;
}

function toHex(buf) {
  const a = new Uint8Array(buf);
  let s = '';
  for (let i = 0; i < a.length; i++) s += a[i].toString(16).padStart(2, '0');
  return s;
}

async function sha256hex(str) {
  return toHex(await crypto.subtle.digest('SHA-256', enc.encode(str)));
}

async function hmacHex(msg, keyStr) {
  const key = await crypto.subtle.importKey('raw', enc.encode(keyStr), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
  return toHex(await crypto.subtle.sign('HMAC', key, enc.encode(msg)));
}

async function pbkdf2(password, saltB64) {
  const km = await crypto.subtle.importKey('raw', enc.encode(password), 'PBKDF2', false, ['deriveBits']);
  const bits = await crypto.subtle.deriveBits(
    { name: 'PBKDF2', salt: b64dec(saltB64), iterations: PBKDF2_ITER, hash: 'SHA-256' },
    km,
    256
  );
  return b64enc(bits);
}

async function aesKey(env) {
  const raw = b64dec(env.ENC_KEY);
  if (raw.length !== 32) throw new HttpError(500, 'bad_key', 'ENC_KEY 必须是 32 字节 base64');
  return crypto.subtle.importKey('raw', raw, 'AES-GCM', false, ['encrypt', 'decrypt']);
}

async function aesEnc(env, text) {
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const key = await aesKey(env);
  const ct = await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, key, enc.encode(text));
  return b64enc(iv) + '.' + b64enc(ct);
}

async function aesDec(env, blob) {
  const [ivB64, ctB64] = String(blob).split('.');
  if (!ivB64 || !ctB64) throw new Error('密文格式不对');
  const key = await aesKey(env);
  const pt = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: b64dec(ivB64) }, key, b64dec(ctB64));
  return dec.decode(pt);
}

async function safeDec(env, blob) {
  try {
    return await aesDec(env, blob);
  } catch {
    return null;
  }
}

function safeEqual(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string') return false;
  if (a.length !== b.length) return false;
  let r = 0;
  for (let i = 0; i < a.length; i++) r |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return r === 0;
}

/**
 * 发信。支持多家服务，用 MAIL_PROVIDER 切换：
 *   brevo | mailjet | sendgrid | smtp2go | resend
 * 需要的变量：
 *   MAIL_FROM       发件邮箱（必须是服务商那边验证过的）
 *   MAIL_FROM_NAME  发件人显示名（可选）
 *   MAIL_API_KEY    密钥（brevo / sendgrid / smtp2go / resend）
 *   MAIL_API_SECRET Mailjet 专用（它的 key 分两段）
 */
async function sendMail(env, to, subject, html) {
  if (env.DEV_MODE === '1') {
    console.log('DEV_MODE mail to', to, subject);
    return;
  }
  const provider = String(env.MAIL_PROVIDER || 'brevo').toLowerCase();
  const from = env.MAIL_FROM;
  const fromName = env.MAIL_FROM_NAME || '老师评价';
  if (!from) throw new HttpError(500, 'mail_not_configured', '没配 MAIL_FROM（发件邮箱）');

  const need = (name) => {
    if (!env[name]) throw new HttpError(500, 'mail_not_configured', '没配 ' + name + '（发信服务密钥）');
    return env[name];
  };

  let r;
  let smtp2goJson = null;

  if (provider === 'brevo') {
    const key = env.MAIL_API_KEY || env.BREVO_API_KEY;
    if (!key) throw new HttpError(500, 'mail_not_configured', '没配 MAIL_API_KEY / BREVO_API_KEY');
    r = await fetch('https://api.brevo.com/v3/smtp/email', {
      method: 'POST',
      headers: { 'api-key': key, 'content-type': 'application/json' },
      body: JSON.stringify({ sender: { name: fromName, email: from }, to: [{ email: to }], subject, htmlContent: html }),
    });
  } else if (provider === 'mailjet') {
    const key = need('MAIL_API_KEY');
    const secret = need('MAIL_API_SECRET');
    r = await fetch('https://api.mailjet.com/v3.1/send', {
      method: 'POST',
      headers: {
        authorization: 'Basic ' + btoa(key + ':' + secret),
        'content-type': 'application/json',
      },
      body: JSON.stringify({
        Messages: [
          {
            From: { Email: from, Name: fromName },
            To: [{ Email: to }],
            Subject: subject,
            HTMLPart: html,
          },
        ],
      }),
    });
  } else if (provider === 'sendgrid') {
    const key = need('MAIL_API_KEY');
    r = await fetch('https://api.sendgrid.com/v3/mail/send', {
      method: 'POST',
      headers: { authorization: 'Bearer ' + key, 'content-type': 'application/json' },
      body: JSON.stringify({
        personalizations: [{ to: [{ email: to }] }],
        from: { email: from, name: fromName },
        subject,
        content: [{ type: 'text/html', value: html }],
      }),
    });
  } else if (provider === 'smtp2go') {
    const key = need('MAIL_API_KEY');
    r = await fetch('https://api.smtp2go.com/v3/email/send', {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ api_key: key, sender: from, to: [to], subject, html_body: html }),
    });
    try {
      smtp2goJson = await r.clone().json();
    } catch {}
  } else if (provider === 'resend') {
    const key = need('MAIL_API_KEY');
    r = await fetch('https://api.resend.com/emails', {
      method: 'POST',
      headers: { authorization: 'Bearer ' + key, 'content-type': 'application/json' },
      body: JSON.stringify({ from: fromName + ' <' + from + '>', to: [to], subject, html }),
    });
  } else {
    throw new HttpError(500, 'bad_mail_provider', '不认识的 MAIL_PROVIDER：' + provider);
  }

  if (!r.ok) {
    const t = await r.text().catch(() => '');
    console.error('mail fail', provider, r.status, t.slice(0, 300));
    throw new HttpError(502, 'mail_failed', '邮件没发出去（' + provider + ' ' + r.status + '），请稍后再试');
  }
  if (smtp2goJson && smtp2goJson.data && smtp2goJson.data.succeeded === 0) {
    console.error('smtp2go rejected', JSON.stringify(smtp2goJson).slice(0, 300));
    throw new HttpError(502, 'mail_failed', '邮件没发出去（smtp2go 拒绝），请稍后再试');
  }
}
/* 独立 Worker 部署用默认导出；Pages Functions 副本尾部另有 onRequest 导出行 */
export default handler;
