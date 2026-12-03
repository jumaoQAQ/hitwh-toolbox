package dev.jumaoqaq.toolbox.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONObject;

/**
 * 实验数据统一存储（数据同步第一步：本地结构统一）。
 *
 * <p>每个实验一份文档：key = {@code "exp.<实验id>"}，value = {@code {"字段名":"值",...}} 的 JSON。
 * 与网页端 {@code localStorage['dw_platform_state_v1'][实验id]} 的逻辑结构一致，
 * 字段名两端同源（同一套输入定义），为后续网页↔手机同步铺路。</p>
 *
 * <p>旧版散键 {@code exp_<id>_<字段>} 在首次读取该实验时自动归并进文档并删除，
 * 老用户升级不丢数据。</p>
 */
final class ExpStore {

    private static final String PREF = "dw_app";
    /** 旧散键前缀。 */
    private static final String LEGACY = "exp_";
    /** 新文档 key 前缀：exp.<id>。 */
    private static final String DOC = "exp.";

    private ExpStore() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    /**
     * 读取该实验整份文档。文档不存在时尝试从旧散键迁移（一次性）。
     * 永不返回 null；解析失败按空文档处理，不影响页面。
     */
    static JSONObject doc(Context c, String expId) {
        SharedPreferences sp = sp(c);
        String key = DOC + expId;
        String raw = sp.getString(key, null);
        JSONObject obj = new JSONObject();
        if (raw != null) {
            try {
                return new JSONObject(raw);
            } catch (Exception e) {
                Log.d("ExpStore", "文档解析失败，按空处理: " + key);
            }
        }
        // 迁移：旧散键 exp_<id>_<字段> → 文档
        String head = LEGACY + expId + "_";
        java.util.Map<String, ?> all = sp.getAll();
        boolean found = false;
        SharedPreferences.Editor ed = sp.edit();
        for (java.util.Map.Entry<String, ?> e : all.entrySet()) {
            String k = e.getKey();
            if (k == null || !k.startsWith(head)) continue;
            Object v = e.getValue();
            if (v == null) continue;
            try {
                obj.put(k.substring(head.length()), String.valueOf(v));
                found = true;
                ed.remove(k);
            } catch (Exception ignore) {
            }
        }
        if (found) {
            ed.putString(key, obj.toString());
            ed.apply();
            Log.d("ExpStore", "已迁移 " + obj.length() + " 个字段到 " + key);
        }
        return obj;
    }

    /** 读单个字段；不存在返回 null（调用方用默认值兜底）。 */
    static String get(Context c, String expId, String field) {
        String v = doc(c, expId).optString(field, null);
        return v == null || v.length() == 0 ? null : v;
    }

    /** 把该实验的全部输入写回文档（覆盖式，字段集合固定）。 */
    static void put(Context c, String expId, String[] fields, String[] values) {
        JSONObject obj = doc(c, expId);
        for (int i = 0; i < fields.length; i++) {
            try {
                obj.put(fields[i], values[i] == null ? "" : values[i]);
            } catch (Exception ignore) {
            }
        }
        sp(c).edit().putString(DOC + expId, obj.toString()).apply();
    }

    // ---- 以下供数据同步（DataSync）使用 ----

    /** 原样覆盖整份文档（远端合并用），不做迁移。 */
    static void putRaw(Context c, String expId, JSONObject obj) {
        sp(c).edit().putString(DOC + expId, obj.toString()).apply();
    }

    /** 删除该实验文档；确实删了返回 true（供墓碑合并判断）。 */
    static boolean remove(Context c, String expId) {
        SharedPreferences sp = sp(c);
        if (sp.getString(DOC + expId, null) == null) return false;
        sp.edit().remove(DOC + expId).apply();
        return true;
    }

    /** 本地已有文档的全部实验 id。 */
    static java.util.List<String> ids(Context c) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        for (String k : sp(c).getAll().keySet()) {
            if (k != null && k.startsWith(DOC)) out.add(k.substring(DOC.length()));
        }
        return out;
    }
}
