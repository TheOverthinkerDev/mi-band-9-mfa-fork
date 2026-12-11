package ovtk.bandotp;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.xiaomi.xms.wearable.Wearable;
import com.xiaomi.xms.wearable.auth.AuthApi;
import com.xiaomi.xms.wearable.auth.Permission;
import com.xiaomi.xms.wearable.message.MessageApi;
import com.xiaomi.xms.wearable.node.Node;
import com.xiaomi.xms.wearable.node.NodeApi;
import com.xiaomi.xms.wearable.tasks.Task;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * The link to the band app, through Xiaomi's wearable SDK (which goes through Mi Fitness).
 * All callbacks arrive on the main thread.
 *
 * Messages are JSON objects with a "type":
 * phone to band: mfa_ping | mfa_config_snapshot {configs: [accounts]}
 * band to phone: mfa_pong {count} | mfa_config_saved {count} | mfa_config_error {reason}
 */
final class BandLink {
    /** error is null on success. */
    interface Callback<T> {
        void done(T value, String error);
    }

    interface ReplyListener {
        void onReply(JSONObject reply);
    }

    static final String PONG = "mfa_pong";
    static final String SAVED = "mfa_config_saved";
    static final String ERROR = "mfa_config_error";

    private static final String BAND_PAGE = "/pages/index";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final NodeApi nodeApi;
    private final AuthApi authApi;
    private final MessageApi messageApi;
    private Node node;

    BandLink(Context context) {
        Context app = context.getApplicationContext();
        nodeApi = Wearable.getNodeApi(app);
        authApi = Wearable.getAuthApi(app);
        messageApi = Wearable.getMessageApi(app);
    }

    boolean hasBand() {
        return node != null;
    }

    private <T> void bind(Task<T> task, Callback<T> callback) {
        task.addOnSuccessListener(value -> main.post(() -> callback.done(value, null)));
        task.addOnFailureListener(e -> main.post(() -> callback.done(null, describe(e))));
    }

    private static String describe(Exception e) {
        String message = e.getMessage();
        return message == null || message.isEmpty() ? e.getClass().getSimpleName() : message;
    }

    /** Finds the connected band. The value is its name, or null with no error when none is connected. */
    void findBand(Callback<String> callback) {
        bind(nodeApi.getConnectedNodes(), (List<Node> nodes, String error) -> {
            node = nodes == null || nodes.isEmpty() ? null : nodes.get(0);
            callback.done(node == null ? null : node.name, error);
        });
    }

    void checkPermission(Callback<Boolean> callback) {
        bind(authApi.checkPermission(node.id, Permission.DEVICE_MANAGER), callback);
    }

    /** Shows Mi Fitness's own consent dialog. */
    void requestPermission(Callback<Boolean> callback) {
        bind(authApi.requestPermission(node.id, Permission.DEVICE_MANAGER), (granted, error) -> {
            boolean ok = false;
            if (granted != null) {
                for (Permission p : granted) ok |= Permission.DEVICE_MANAGER.getName().equals(p.getName());
            }
            callback.done(ok, error);
        });
    }

    void isBandAppInstalled(Callback<Boolean> callback) {
        bind(nodeApi.isWearAppInstalled(node.id), callback);
    }

    void openBandApp(Callback<Void> callback) {
        bind(nodeApi.launchWearApp(node.id, BAND_PAGE), callback);
    }

    void listen(ReplyListener listener, Callback<Void> callback) {
        bind(messageApi.addListener(node.id, (nodeId, bytes) -> {
            try {
                JSONObject reply = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
                main.post(() -> listener.onReply(reply));
            } catch (JSONException ignored) {
                // Not one of ours.
            }
        }), callback);
    }

    void stopListening() {
        if (node != null) messageApi.removeListener(node.id);
    }

    void ping(Callback<Void> callback) {
        try {
            send(new JSONObject().put("type", "mfa_ping"), callback);
        } catch (JSONException e) {
            callback.done(null, describe(e));
        }
    }

    /** Sends all accounts in one snapshot; the band replaces its list and answers with SAVED. */
    void sendAccounts(List<Account> accounts, Callback<Void> callback) {
        try {
            long now = System.currentTimeMillis();
            JSONArray configs = new JSONArray();
            for (int i = 0; i < accounts.size(); i++) configs.put(accounts.get(i).toBandJson(i, now));
            send(new JSONObject()
                    .put("type", "mfa_config_snapshot")
                    .put("version", 1)
                    .put("sentAt", now)
                    .put("configs", configs), callback);
        } catch (JSONException e) {
            callback.done(null, describe(e));
        }
    }

    private void send(JSONObject message, Callback<Void> callback) {
        bind(messageApi.sendMessage(node.id, message.toString().getBytes(StandardCharsets.UTF_8)), callback);
    }
}
