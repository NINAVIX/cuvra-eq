package studio.airwave;

import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.Virtualizer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import org.json.JSONObject;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Session effects managed on the service's main thread. */
final class StreamingSurround {
    private static final int MAX_SESSIONS = 16;
    private final AudioManager audio;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AudioAttributes media = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).build();
    private final Map<Integer, String> sessions = new HashMap<>();
    private final Map<Integer, Virtualizer> effects = new HashMap<>();
    private final Set<Integer> attempted = new HashSet<>();
    private final Runnable routeCheck = this::refresh;
    private boolean enabled;
    private volatile String state;

    StreamingSurround(AudioManager audio) {
        this.audio = audio;
        publish("Streaming surround is off.", 0);
    }

    String state() { return state; }

    void outputLost() {
        if (!enabled) return;
        releaseAll();
        publish("Waiting for Bluetooth headphone output.", 0);
    }

    void open(int id, String owner) {
        if (sessions.size() >= MAX_SESSIONS || sessions.containsKey(id)) return;
        sessions.put(id, owner);
        if (enabled) refresh();
    }

    void close(int id, String owner) {
        if (!owner.equals(sessions.get(id))) return;
        sessions.remove(id);
        attempted.remove(id);
        release(effects.remove(id));
        if (enabled) refresh();
    }

    void setEnabled(boolean requested) {
        enabled = requested && supported();
        if (enabled) {
            refresh();
        } else {
            handler.removeCallbacks(routeCheck);
            releaseAll();
            publish("Streaming surround is off.", 0);
        }
    }

    private boolean supported() { return Build.VERSION.SDK_INT >= 33 && audio != null; }

    private boolean bluetoothMediaRoute() {
        if (Build.VERSION.SDK_INT < 33 || audio == null) return false;
        try {
            var devices = audio.getAudioDevicesForAttributes(media);
            return !devices.isEmpty() && devices.stream().allMatch(device ->
                    device.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                    || device.getType() == AudioDeviceInfo.TYPE_BLE_HEADSET);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void refresh() {
        handler.removeCallbacks(routeCheck);
        if (!enabled) return;
        if (bluetoothMediaRoute()) {
            for (int id : sessions.keySet()) {
                if (attempted.add(id)) attach(id);
            }
            int active = 0;
            for (Virtualizer effect : effects.values()) {
                try {
                    if (effect.hasControl() && effect.getEnabled()) active++;
                } catch (RuntimeException ignored) { }
            }
            String message = active > 0 ? "Surround attached to " + active + " playback session(s)."
                    : sessions.isEmpty() ? "Waiting for a compatible player. Restart playback to announce its session."
                    : "The session did not accept surround. Try another player or restart playback.";
            publish(message, active);
        } else {
            releaseAll();
            publish("Waiting for Bluetooth headphone output.", 0);
        }
        handler.postDelayed(routeCheck, 1500);
    }

    private void attach(int id) {
        Virtualizer effect = null;
        try {
            effect = new Virtualizer(0, id);
            if (!effect.hasControl() || effect.getEnabled()
                    || !effect.canVirtualize(AudioFormat.CHANNEL_OUT_STEREO, Virtualizer.VIRTUALIZATION_MODE_BINAURAL)) return;
            if (effect.setEnabled(true) != AudioEffect.SUCCESS) return;
            effects.put(id, effect);
            effect = null;
        } catch (RuntimeException ignored) {
            // Some players or device implementations reject third-party effects.
        } finally {
            if (effect != null) effect.release();
        }
    }

    private void releaseAll() {
        for (Virtualizer effect : effects.values()) release(effect);
        effects.clear();
        attempted.clear();
    }

    private void release(Virtualizer effect) {
        if (effect == null) return;
        try {
            if (effect.hasControl()) effect.setEnabled(false);
        } catch (RuntimeException ignored) {
            // The player may have already closed its session.
        } finally {
            effect.release();
        }
    }

    private void publish(String message, int count) {
        if (!supported()) message = "Streaming surround requires Android 13 or newer.";
        state = "{\"supported\":" + supported() + ",\"enabled\":" + enabled
                + ",\"count\":" + count + ",\"message\":" + JSONObject.quote(message) + "}";
    }
}
