package com.altvos;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import javax.net.ssl.SSLException;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Weather beside the clock, ported from Aerial Lite's Weather.kt to Java for API 23.
 * Open-Meteo (no key, reachable from China) for a place guessed from the network's
 * IP address (ipwho.is, then ipinfo.io). Refreshed at most once an hour while Home
 * is in the foreground; cached readings survive restarts for up to 12 hours.
 */
final class Weather {
    private static final String TAG = "altvOS";
    private static final long REFRESH_MS = 60 * 60 * 1000L;
    private static final long RETRY_MS = 3 * 60 * 1000L;
    private static final long RELOCATE_MS = 24 * 60 * 60 * 1000L;
    private static final long STALE_MS = 3 * 60 * 60 * 1000L;
    private static final long SHOWN_MS = 12 * 60 * 60 * 1000L;
    private static final int NONE = Integer.MIN_VALUE;

    static final int CLEAR = 0, PARTLY = 1, CLOUDY = 2, FOG = 3, RAIN = 4, SNOW = 5, THUNDER = 6;

    private static SharedPreferences prefs;
    private static Context app;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static long lastAttempt = Long.MIN_VALUE / 2;
    private static boolean failed, inFlight, active;
    private static int failures;
    private static volatile String line = "";
    private static volatile int kind = -1, day = 1;
    private static final Runnable TICK = new Runnable() {
        @Override public void run() {
            if (!active) return;
            refreshIfStale(true, false);
            main.postDelayed(this, 60 * 1000L);
        }
    };

    private Weather() { }

    static void init(Context context) {
        if (prefs != null) return;
        app = context.getApplicationContext();
        prefs = app.getSharedPreferences("weather", Context.MODE_PRIVATE);
        restore();
    }

    private static void restore() {
        long readAt = prefs.getLong("fetched_at", 0);
        if (System.currentTimeMillis() - readAt >= SHOWN_MS) { line = ""; kind = -1; return; }
        int k = prefs.getInt("kind", -1);
        if (k < CLEAR || k > THUNDER) { line = ""; kind = -1; return; }
        kind = k;
        day = prefs.getInt("day", 1);
        line = format(prefs.getInt("celsius", 0), k, prefs.getString("place", null),
                prefs.getInt("high", NONE), prefs.getInt("low", NONE),
                System.currentTimeMillis() - readAt);
    }

    static void resume(Context context) {
        init(context);
        active = true;
        main.removeCallbacks(TICK);
        main.postDelayed(TICK, 2 * 1000L);
        refreshIfStale(true, false);
    }

    static void pause() {
        active = false;
        main.removeCallbacks(TICK);
    }

    static String text() { return line; }
    static int kind() { return kind; }
    static boolean day() { return day == 1; }

    private static long retryMs() {
        long ms = RETRY_MS << Math.min(Math.max(failures - 1, 0), 5);
        return Math.min(ms, REFRESH_MS);
    }

    private static void refreshIfStale(boolean force, boolean networkUp) {
        if (prefs == null || inFlight) return;
        long elapsed = SystemClock.elapsedRealtime();
        long since = lastAttempt < 0L ? REFRESH_MS : elapsed - lastAttempt;
        if (!force && since < REFRESH_MS && !(failed && (since >= retryMs() || networkUp))) return;
        lastAttempt = elapsed;
        inFlight = true;
        new Thread(new Runnable() {
            @Override public void run() {
                Reading reading = null;
                try { reading = fetch(); }
                catch (Exception error) { Log.w(TAG, "weather unavailable", error); }
                failed = reading == null;
                failures = reading == null ? failures + 1 : 0;
                inFlight = false;
                if (reading == null) return;
                final Reading result = reading;
                final long at = System.currentTimeMillis();
                String place = prefs.getString("place", null);
                prefs.edit()
                        .putLong("fetched_at", at)
                        .putInt("celsius", reading.celsius)
                        .putInt("kind", reading.kind)
                        .putInt("day", reading.day)
                        .putInt("high", reading.high == null ? NONE : reading.high)
                        .putInt("low", reading.low == null ? NONE : reading.low)
                        .apply();
                final String shown = format(result.celsius, result.kind, place,
                        result.high, result.low, 0);
                main.post(new Runnable() {
                    @Override public void run() {
                        line = shown;
                        kind = result.kind;
                        day = result.day;
                    }
                });
            }
        }, "altvos-weather").start();
    }

    private static final class Reading {
        final int celsius, kind, day;
        final Integer high, low;
        Reading(int celsius, int kind, int day, Integer high, Integer low) {
            this.celsius = celsius; this.kind = kind; this.day = day;
            this.high = high; this.low = low;
        }
    }

    private static final class Guess {
        final float lat, lon;
        final String city;
        final boolean cn;
        Guess(float lat, float lon, String city, boolean cn) {
            this.lat = lat; this.lon = lon; this.city = city; this.cn = cn;
        }
    }

    private static Reading fetch() throws Exception {
        float lat = prefs.getFloat("lat", Float.NaN);
        float lon = prefs.getFloat("lon", Float.NaN);
        if (Float.isNaN(lat) || Float.isNaN(lon)
                || System.currentTimeMillis() - prefs.getLong("located_at", 0) > RELOCATE_MS) {
            Guess guess = locate();
            if (guess == null) throw new IOException("no location");
            lat = guess.lat;
            lon = guess.lon;
            String name = guess.city;
            if (guess.cn && "zh".equals(java.util.Locale.getDefault().getLanguage()) && name != null) {
                String zh = CITIES.get(name.toLowerCase(java.util.Locale.ROOT));
                if (zh != null) name = zh;
            }
            prefs.edit().putFloat("lat", lat).putFloat("lon", lon).putString("place", name)
                    .putLong("located_at", System.currentTimeMillis()).apply();
        }
        String url = "https://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lon
                + "&current=temperature_2m,weather_code,is_day"
                + "&daily=temperature_2m_max,temperature_2m_min&forecast_days=1&timezone=auto";
        JSONObject json = new JSONObject(get(url));
        JSONObject current = json.getJSONObject("current");
        JSONObject daily = json.optJSONObject("daily");
        Integer high = dayValue(daily, "temperature_2m_max");
        Integer low = dayValue(daily, "temperature_2m_min");
        return new Reading(
                (int) Math.round(current.getDouble("temperature_2m")),
                kindOf(current.getInt("weather_code")),
                current.optInt("is_day", 1) == 1 ? 1 : 0, high, low);
    }

    private static Integer dayValue(JSONObject daily, String key) {
        if (daily == null) return null;
        JSONArray array = daily.optJSONArray(key);
        if (array == null || array.length() == 0) return null;
        double v = array.optDouble(0);
        return Double.isNaN(v) ? null : (int) Math.round(v);
    }

    private static int kindOf(int code) {
        if (code == 0) return CLEAR;
        if (code == 1 || code == 2) return PARTLY;
        if (code == 3) return CLOUDY;
        if (code == 45 || code == 48) return FOG;
        if (code >= 71 && code <= 77 || code == 85 || code == 86) return SNOW;
        if (code >= 95 && code <= 99) return THUNDER;
        return RAIN;
    }

    private static String format(int celsius, int k, String place, Integer high, Integer low, long age) {
        StringBuilder text = new StringBuilder();
        text.append(celsius).append('°');
        text.append(' ').append(condition(k));
        if (high != null && low != null) text.append(' ').append(high).append('°').append('/').append(low).append('°');
        if (place != null && !place.isEmpty()) text.append(" · ").append(place);
        if (age >= STALE_MS) text.append(" · ").append((int) (age / (60 * 60 * 1000L))).append("小时前");
        return text.toString();
    }

    private static String condition(int k) {
        switch (k) {
            case CLEAR: return "晴";
            case PARTLY: return "多云";
            case CLOUDY: return "阴";
            case FOG: return "雾";
            case RAIN: return "雨";
            case SNOW: return "雪";
            case THUNDER: return "雷阵雨";
            default: return "";
        }
    }

    private static Guess locate() throws Exception {
        String v4 = null;
        for (int i = 0; i < 2 && v4 == null; i++) {
            if (i > 0) Thread.sleep(1500);
            try {
                String candidate = get("https://ipv4.icanhazip.com").trim();
                if (candidate.matches("^\\d{1,3}(\\.\\d{1,3}){3}$")) v4 = candidate;
            } catch (Exception ignored) { }
        }
        try {
            JSONObject ip = new JSONObject(get("https://ipwho.is/" + (v4 == null ? "" : v4)));
            if (ip.optBoolean("success", true)) {
                return new Guess((float) ip.getDouble("latitude"), (float) ip.getDouble("longitude"),
                        blank(ip.optString("city")), "CN".equalsIgnoreCase(ip.optString("country_code")));
            }
        } catch (Exception error) { Log.w(TAG, "ipwho.is", error); }
        JSONObject ip = new JSONObject(get("https://ipinfo.io/" + (v4 == null ? "" : v4) + "/json"));
        String[] loc = ip.getString("loc").split(",");
        return new Guess(Float.parseFloat(loc[0]), Float.parseFloat(loc[1]),
                blank(ip.optString("city")), "CN".equals(ip.optString("country")));
    }

    private static String blank(String s) { return s == null || s.isEmpty() ? null : s; }

    /** Old Androids do not trust the Let's Encrypt root these hosts use; retry over plain HTTP. */
    private static String get(String url) throws IOException {
        try {
            return read(url);
        } catch (SSLException | SocketTimeoutException error) {
            return read(url.replaceFirst("^https://", "http://"));
        }
    }

    private static String read(String url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(6000);
        connection.setReadTimeout(6000);
        connection.setRequestProperty("User-Agent", "altvOS/1.0");
        try {
            int status = connection.getResponseCode();
            if (status != 200) throw new IOException("HTTP " + status);
            InputStream stream = connection.getInputStream();
            BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder();
            char[] buffer = new char[2048];
            int n;
            while ((n = reader.read(buffer)) >= 0) out.append(buffer, 0, n);
            reader.close();
            return out.toString();
        } finally {
            connection.disconnect();
        }
    }

    /** Common Chinese city names reported in English by the IP geocoders. */
    private static final HashMap<String, String> CITIES = new HashMap<>();
    static {
        String[][] pairs = {
            {"beijing", "北京"}, {"shanghai", "上海"}, {"guangzhou", "广州"}, {"shenzhen", "深圳"},
            {"tianjin", "天津"}, {"chongqing", "重庆"}, {"hangzhou", "杭州"}, {"nanjing", "南京"},
            {"wuhan", "武汉"}, {"chengdu", "成都"}, {"xian", "西安"}, {"suzhou", "苏州"},
            {"zhengzhou", "郑州"}, {"changsha", "长沙"}, {"shandong", "山东"}, {"qingdao", "青岛"},
            {"jinan", "济南"}, {"hefei", "合肥"}, {"fuzhou", "福州"}, {"xiamen", "厦门"},
            {"kunming", "昆明"}, {"nanning", "南宁"}, {"guiyang", "贵阳"}, {"haikou", "海口"},
            {"shenyang", "沈阳"}, {"dalian", "大连"}, {"changchun", "长春"}, {"harbin", "哈尔滨"},
            {"shijiazhuang", "石家庄"}, {"taiyuan", "太原"}, {"nanchang", "南昌"}, {"lanzhou", "兰州"},
            {"yinchuan", "银川"}, {"xining", "西宁"}, {"urumqi", "乌鲁木齐"}, {"hohhot", "呼和浩特"},
            {"shangqiu", "商丘"}, {"luoyang", "洛阳"}, {"baoding", "保定"}, {"langfang", "廊坊"},
            {"dongguan", "东莞"}, {"foshan", "佛山"}, {"zhuhai", "中山"}, {"huizhou", "惠州"},
            {"wenzhou", "温州"}, {"ningbo", "宁波"}, {"wuxi", "无锡"}, {"changzhou", "常州"},
            {"nantong", "南通"}, {"xuzhou", "徐州"}, {"yantai", "烟台"}, {"weifang", "潍坊"},
            {"zibo", "淄博"}, {"taian", "泰安"}, {"jining", "济宁"}, {"linyi", "临沂"},
            {"handan", "邯郸"}, {"tangshan", "唐山"}, {"qinhuangdao", "秦皇岛"}, {"weihai", "威海"},
            {"quanzhou", "泉州"}, {"putian", "莆田"}, {"zhanjiang", "湛江"}, {"maoming", "茂名"},
            {"guilin", "桂林"}, {"liuzhou", "柳州"}, {"mianyang", "绵阳"}, {"deyang", "德阳"},
            {"yueyang", "岳阳"}, {"hengyang", "衡阳"}, {"xiangyang", "襄阳"}, {"yichang", "宜昌"},
            {"kaifeng", "开封"}, {"xinxiang", "新乡"}, {"nanyang", "南阳"}, {"anyang", "安阳"},
        };
        for (String[] pair : pairs) CITIES.put(pair[0], pair[1]);
    }
}
