package tv.onibi.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One foreground-only weather feed and persisted cache, shared by Home and Live TV. */
final class Weather {
    static final String ENABLED = "liverpool_weather";
    static final long REFRESH = 15 * 60_000L, STALE = 2 * 60 * 60_000L;
    static final String HOST = "https://kanso-weather-nmo.vercel.app/api/weather";
    // Same coarse postcode-area model grid; fallback only when our endpoint is unavailable.
    static final String DIRECT = "https://api.open-meteo.com/v1/forecast?latitude=53.43&longitude=-2.95&current=temperature_2m,weather_code,is_day&timeformat=unixtime&timezone=UTC";
    private static Weather instance;
    private final SharedPreferences prefs;
    private final android.net.ConnectivityManager network;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Runnable> listeners = new LinkedHashSet<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "OnibiWeather");
        thread.setDaemon(true);
        return thread;
    });
    private final Runnable refresh = this::refresh;
    private final Runnable expires = this::notifyListeners;
    private boolean inFlight;
    private Reading cached;
    private long lastAttempt;

    static Weather get(Context c) {
        if (instance == null) instance = new Weather(c.getApplicationContext());
        return instance;
    }

    Weather(Context c) {
        network = c.getSystemService(android.net.ConnectivityManager.class);
        prefs = c.getSharedPreferences("header_weather", Context.MODE_PRIVATE);
        try { cached = parse(new JSONObject(prefs.getString("weather_v2", "{}")), System.currentTimeMillis()); }
        catch (Exception ignored) { /* Ignore old-format and expired readings. */ }
    }

    boolean enabled() { return prefs.getBoolean(ENABLED, true); }

    static final class Reading {
        final String text;
        final int code;
        final boolean day;
        final long observed;
        Reading(String text, int code, boolean day, long observed) {
            this.text = text; this.code = code; this.day = day; this.observed = observed;
        }
        boolean fresh(long now) { return observed <= now + REFRESH && now - observed < STALE; }
    }

    Reading current(long now) {
        return enabled() && cached != null && cached.fresh(now) ? cached : null;
    }

    void setEnabled(boolean value) {
        prefs.edit().putBoolean(ENABLED, value).apply();
        notifyListeners();
        if (value) schedule();
        else { main.removeCallbacks(refresh); main.removeCallbacks(expires); }
    }

    void start(Runnable changed) {
        listeners.add(changed);
        changed.run();
        schedule();
    }

    void stop(Runnable changed) {
        listeners.remove(changed);
        if (listeners.isEmpty()) {
            main.removeCallbacks(refresh);
            main.removeCallbacks(expires);
        }
    }

    private void schedule() {
        main.removeCallbacks(refresh);
        main.removeCallbacks(expires);
        if (!enabled() || listeners.isEmpty()) return;
        long now = System.currentTimeMillis();
        if (current(now) != null) main.postDelayed(expires, Math.max(1, cached.observed + STALE - now));
        if (inFlight) return;
        // Use the model timestamp and last attempt to avoid duplicate requests on view switches.
        long age = now - lastAttempt;
        if (lastAttempt != 0 && age >= 0 && age < REFRESH) main.postDelayed(refresh, REFRESH - age);
        else refresh();
    }

    private void refresh() {
        if (!enabled() || listeners.isEmpty() || inFlight) return;
        if (network == null || network.getActiveNetwork() == null) {
            main.postDelayed(refresh, 60_000L);
            return;
        }
        inFlight = true;
        lastAttempt = System.currentTimeMillis();
        worker.execute(() -> {
            JSONObject payload = null;
            Reading reading = null;
            try {
                payload = new JSONObject(HeaderWeatherKt.weatherText(HOST, 8192));
                reading = parse(payload, System.currentTimeMillis());
            } catch (Exception e) {
                Log.w("OnibiWeather", "Hosted weather unavailable; trying provider", e);
                try {
                    JSONObject direct = new JSONObject(HeaderWeatherKt.weatherText(DIRECT, 32768)).getJSONObject("current");
                    payload = new JSONObject().put("schema", 1)
                            .put("temperature_c", direct.getDouble("temperature_2m"))
                            .put("weather_code", direct.getInt("weather_code"))
                            .put("is_day", direct.getInt("is_day"))
                            .put("observed_at", direct.getLong("time"));
                    reading = parse(payload, System.currentTimeMillis());
                } catch (Exception failure) {
                    Log.w("OnibiWeather", "Weather unavailable; retaining fresh cached data", failure);
                }
            }
            final JSONObject result = payload;
            final Reading next = reading;
            main.post(() -> {
                inFlight = false;
                if (next != null && (cached == null || !cached.fresh(System.currentTimeMillis()) || next.observed >= cached.observed)) {
                    cached = next;
                    prefs.edit().putString("weather_v2", result.toString()).apply();
                }
                notifyListeners();
                schedule();
            });
        });
    }

    private void notifyListeners() {
        for (Runnable listener : new LinkedHashSet<>(listeners)) listener.run();
    }

    static Reading parse(JSONObject result, long now) throws Exception {
        if (result.getInt("schema") != 1) throw new IOException("Unknown weather schema");
        int code = result.getInt("weather_code");
        int day = result.getInt("is_day");
        long seconds = result.getLong("observed_at");
        if (day != 0 && day != 1 || seconds <= 0 || seconds > Long.MAX_VALUE / 1000)
            throw new IOException("Invalid weather timestamp/day");
        Reading reading = new Reading(format(result.getDouble("temperature_c"), code), code, day == 1, seconds * 1000L);
        if (!reading.fresh(now)) throw new IOException("Stale weather");
        return reading;
    }

    static String format(double celsius, int code) throws IOException {
        if (!Double.isFinite(celsius) || celsius < -100 || celsius > 70) throw new IOException("Invalid weather");
        String condition;
        switch (code) {
            case 0: condition = "Clear"; break;
            case 1: case 2: condition = "Partly cloudy"; break;
            case 3: condition = "Cloudy"; break;
            case 45: case 48: condition = "Fog"; break;
            case 51: case 53: case 55: case 56: case 57: condition = "Drizzle"; break;
            case 61: case 63: case 65: case 66: case 67: case 80: case 81: case 82: condition = "Rain"; break;
            case 71: case 73: case 75: case 77: case 85: case 86: condition = "Snow"; break;
            case 95: case 96: case 99: condition = "Thunderstorms"; break;
            default: throw new IOException("Unknown condition");
        }
        return Math.round(celsius) + "°C · " + condition;
    }
}
