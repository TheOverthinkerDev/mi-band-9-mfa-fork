package ovtk.bandotp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * One screen: connect to the band, load a 2FAS backup file, send its accounts to the band.
 * Accounts can be removed from the loaded list before sending, and the band's list can be erased.
 * Secrets are only ever held in memory; nothing is written to the phone.
 * An optional PIN (with fingerprint as a shortcut) locks the screen when the app opens or returns.
 */
public final class MainActivity extends Activity {
    private static final int PICK_FILE = 1;
    private static final int MAX_FILE_BYTES = 4 * 1024 * 1024;
    private static final long REPLY_TIMEOUT_MS = 15000;
    /** Leaving the app for longer than this locks it again. */
    private static final long RELOCK_AFTER_MS = 30000;

    private static final int COLOR_TEXT = 0xFFFFFFFF;
    private static final int COLOR_DIM = 0xFF9AA0A6;
    private static final int COLOR_ACCENT = 0xFF34C9A0; // brand_green_bright
    private static final int COLOR_CARD = 0xFF17191A;
    private static final int COLOR_OK = 0xFF7BD88F;
    private static final int COLOR_ERROR = 0xFFFFB4AB;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable replyTimeout = this::onReplyTimeout;

    private BandLink band;
    private AppLock lock;
    private View mainView;
    private boolean locked;
    private boolean pickingFile; // the file picker is our own step, not "leaving the app"
    private long stoppedAt;
    private TextView lockMessage;
    private TextView lockStatusText;
    private TextView setPinButton;
    private TextView removePinButton;
    private TextView fingerprintButton;
    private boolean permissionGranted;
    private boolean listening;
    private String waitingFor; // BandLink.PONG or BandLink.SAVED while a reply is expected

    private List<Account> accounts = new ArrayList<>();
    private List<String> skipped = new ArrayList<>();
    private boolean erasing; // the snapshot being confirmed is the empty one sent by "Erase"

    private TextView bandText;
    private TextView permissionText;
    private TextView bandAppText;
    private TextView grantButton;
    private TextView openButton;
    private TextView testButton;
    private TextView fileText;
    private LinearLayout listBox;
    private TextView listText;
    private TextView sendButton;
    private TextView eraseButton;
    private TextView resultText;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        // Keeps the screen out of screenshots and the recent-apps preview.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        band = new BandLink(this);
        lock = new AppLock(this);
        mainView = buildUi();
        updateButtons();
        updateLockCard();
        if (lock.hasPin()) showLockScreen();
        else setContentView(mainView);
    }

    @Override
    protected void onStart() {
        super.onStart();
        boolean awayLong = stoppedAt > 0 && SystemClock.elapsedRealtime() - stoppedAt > RELOCK_AFTER_MS;
        stoppedAt = 0;
        if (awayLong && !locked && lock.hasPin()) showLockScreen();
    }

    @Override
    protected void onStop() {
        if (!pickingFile) stoppedAt = SystemClock.elapsedRealtime();
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshBand();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(replyTimeout);
        if (listening) band.stopListening();
        accounts = new ArrayList<>();
        super.onDestroy();
    }

    // ---- App lock ---------------------------------------------------------------------------

    private void showLockScreen() {
        locked = true;
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = dp(28);
        column.setPadding(pad, dp(96), pad, pad);
        column.setFitsSystemWindows(true);

        TextView title = text("Band OTP", 28, COLOR_TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        column.addView(title);
        TextView hint = text("Enter your PIN", 15, COLOR_DIM);
        hint.setGravity(Gravity.CENTER);
        column.addView(hint);

        EditText input = pinField("PIN");
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(-1, -2);
        inputLp.topMargin = dp(24);
        column.addView(input, inputLp);

        lockMessage = text("", 14, COLOR_ERROR);
        lockMessage.setGravity(Gravity.CENTER);
        column.addView(lockMessage);

        button(column, "Unlock", true, v -> {
            char[] pin = chars(input);
            input.setText("");
            tryPin(pin);
        });
        if (canUseFingerprint()) {
            button(column, "Use fingerprint", false, v -> askFingerprint(this::unlock));
        }
        setContentView(column);
        showLockWait();
        if (canUseFingerprint()) askFingerprint(this::unlock);
    }

    private void tryPin(char[] pin) {
        int wait = lock.lockSeconds();
        if (wait > 0) {
            lockMessage.setText("Too many wrong tries. Wait " + wait + " s.");
        } else if (lock.check(pin)) {
            unlock();
        } else {
            wait = lock.lockSeconds();
            lockMessage.setText(wait > 0 ? "Too many wrong tries. Wait " + wait + " s." : "Wrong PIN.");
        }
        java.util.Arrays.fill(pin, '\0');
    }

    private void showLockWait() {
        int wait = lock.lockSeconds();
        if (wait > 0) lockMessage.setText("Too many wrong tries. Wait " + wait + " s.");
    }

    private void unlock() {
        lock.onUnlocked();
        locked = false;
        lockMessage = null;
        setContentView(mainView);
        updateLockCard();
    }

    private boolean fingerprintAvailable() {
        BiometricManager manager = getSystemService(BiometricManager.class);
        return manager != null
                && manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS;
    }

    private boolean canUseFingerprint() {
        return lock.fingerprintEnabled() && fingerprintAvailable();
    }

    /** Shows the system fingerprint prompt; onSuccess runs only when the phone accepted the finger. */
    private void askFingerprint(Runnable onSuccess) {
        BiometricPrompt prompt = new BiometricPrompt.Builder(this)
                .setTitle("Unlock Band OTP")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                .setNegativeButton("Use PIN", getMainExecutor(), (dialog, which) -> { })
                .build();
        prompt.authenticate(new CancellationSignal(), getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
            @Override
            public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                onSuccess.run();
            }
        });
    }

    private void updateLockCard() {
        boolean hasPin = lock.hasPin();
        lockStatusText.setText(!hasPin ? "No PIN set. Anyone who opens this app can use it."
                : lock.fingerprintEnabled() ? "Locked with a PIN. Fingerprint unlock is on."
                : "Locked with a PIN.");
        setPinButton.setText(hasPin ? "Change PIN" : "Set a PIN");
        removePinButton.setVisibility(hasPin ? View.VISIBLE : View.GONE);
        fingerprintButton.setVisibility(hasPin ? View.VISIBLE : View.GONE);
        fingerprintButton.setText(lock.fingerprintEnabled() ? "Turn off fingerprint unlock" : "Turn on fingerprint unlock");
    }

    private void changePin() {
        if (lock.hasPin()) askCurrentPin("Change PIN", this::askNewPin);
        else askNewPin();
    }

    private void removePin() {
        askCurrentPin("Remove PIN", () -> {
            lock.clear();
            updateLockCard();
        });
    }

    private void toggleFingerprint() {
        if (lock.fingerprintEnabled()) {
            lock.setFingerprintEnabled(false);
            updateLockCard();
        } else if (!fingerprintAvailable()) {
            showDialog("Fingerprint is not available",
                    "Add a fingerprint in the phone's settings first, then try again.");
        } else {
            // Turning it on takes the PIN, then one accepted fingerprint, so a stranger cannot add this shortcut.
            askCurrentPin("Turn on fingerprint unlock", () -> askFingerprint(() -> {
                lock.setFingerprintEnabled(true);
                updateLockCard();
            }));
        }
    }

    private void askCurrentPin(String title, Runnable onCorrect) {
        EditText input = pinField("Current PIN");
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(padded(input))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Continue", (d, w) -> {
                    char[] pin = chars(input);
                    int wait = lock.lockSeconds();
                    if (wait > 0) {
                        showDialog("Too many wrong tries", "Wait " + wait + " s, then try again.");
                    } else if (lock.check(pin)) {
                        onCorrect.run();
                    } else {
                        wait = lock.lockSeconds();
                        showDialog("Wrong PIN", wait > 0 ? "Wait " + wait + " s, then try again." : "Nothing was changed.");
                    }
                    java.util.Arrays.fill(pin, '\0');
                })
                .show();
    }

    private void askNewPin() {
        EditText first = pinField("New PIN (" + AppLock.MIN_PIN + " to " + AppLock.MAX_PIN + " digits)");
        EditText second = pinField("Repeat the PIN");
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(first);
        box.addView(second);
        new AlertDialog.Builder(this)
                .setTitle("New PIN")
                .setView(padded(box))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (d, w) -> {
                    char[] pin = chars(first);
                    char[] again = chars(second);
                    if (!AppLock.isValidPin(new String(pin))) {
                        showDialog("PIN not saved", "Use " + AppLock.MIN_PIN + " to " + AppLock.MAX_PIN + " digits.");
                    } else if (!java.util.Arrays.equals(pin, again)) {
                        showDialog("PIN not saved", "The two entries were not the same.");
                    } else if (!lock.setPin(pin)) {
                        showDialog("PIN not saved", "This phone could not store the PIN.");
                    }
                    java.util.Arrays.fill(pin, '\0');
                    java.util.Arrays.fill(again, '\0');
                    updateLockCard();
                })
                .show();
    }

    private EditText pinField(String hint) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        input.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(AppLock.MAX_PIN)});
        input.setHint(hint);
        input.setTextColor(COLOR_TEXT);
        input.setHintTextColor(COLOR_DIM);
        return input;
    }

    private static char[] chars(EditText input) {
        char[] value = new char[input.length()];
        input.getText().getChars(0, input.length(), value, 0);
        return value;
    }

    private View padded(View content) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        box.addView(content, new LinearLayout.LayoutParams(-1, -2));
        return box;
    }

    private void showDialog(String title, String message) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("OK", null).show();
    }

    // ---- Band -------------------------------------------------------------------------------

    private void refreshBand() {
        bandText.setText("Band: looking…");
        band.findBand((name, error) -> {
            permissionGranted = false;
            if (error != null) {
                bandText.setText("Band: cannot reach Mi Fitness (" + error + ")");
            } else if (name == null) {
                bandText.setText("Band: none connected. Open Mi Fitness and connect your band.");
            } else {
                bandText.setText("Band: " + (name.isEmpty() ? "connected" : name));
            }
            permissionText.setText("Permission: –");
            bandAppText.setText("Band app: –");
            updateButtons();
            if (band.hasBand()) checkPermission();
        });
    }

    private void checkPermission() {
        band.checkPermission((granted, error) -> onPermission(Boolean.TRUE.equals(granted), error));
    }

    private void onPermission(boolean granted, String error) {
        permissionGranted = granted;
        if (error != null) permissionText.setText("Permission: check failed (" + error + ")");
        else permissionText.setText(granted ? "Permission: granted" : "Permission: not granted yet");
        updateButtons();
        if (!granted) return;

        band.isBandAppInstalled((installed, e) -> {
            if (e != null) bandAppText.setText("Band app: check failed (" + e + ")");
            else if (Boolean.TRUE.equals(installed)) bandAppText.setText("Band app: installed");
            else bandAppText.setText("Band app: not installed. Install the .rpk on the band first.");
        });
        if (!listening) {
            band.listen(this::onReply, (v, e) -> listening = e == null);
        }
    }

    private void grantPermission() {
        permissionText.setText("Permission: asking Mi Fitness…");
        band.requestPermission((granted, error) -> onPermission(Boolean.TRUE.equals(granted), error));
    }

    private void openBandApp() {
        band.openBandApp((v, error) ->
                showResult(error == null ? "Asked the band to open Band OTP." : "Could not open the band app: " + error,
                        error == null ? COLOR_DIM : COLOR_ERROR));
    }

    private void testLink() {
        showResult("Testing the link…", COLOR_DIM);
        band.ping((v, error) -> {
            if (error != null) showResult("Test failed: " + error, COLOR_ERROR);
            else expectReply(BandLink.PONG);
        });
    }

    private void sendToBand() {
        if (accounts.isEmpty()) return;
        int count = accounts.size();
        erasing = false;
        showResult("Sending " + count + " accounts…", COLOR_DIM);
        band.sendAccounts(accounts, (v, error) -> {
            if (error != null) showResult("Sending failed: " + error, COLOR_ERROR);
            else expectReply(BandLink.SAVED);
        });
    }

    private void confirmEraseBand() {
        new AlertDialog.Builder(this)
                .setTitle("Erase all accounts on the band?")
                .setMessage("The band will show no codes until you send accounts again. "
                        + "Your accounts in 2FAS are not affected.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Erase", (d, w) -> eraseBand())
                .show();
    }

    /** The band replaces its list with whatever snapshot arrives, so an empty one erases it. */
    private void eraseBand() {
        erasing = true;
        showResult("Erasing the band's accounts…", COLOR_DIM);
        band.sendAccounts(new ArrayList<>(), (v, error) -> {
            if (error != null) showResult("Erasing failed: " + error, COLOR_ERROR);
            else expectReply(BandLink.SAVED);
        });
    }

    private void expectReply(String type) {
        waitingFor = type;
        main.removeCallbacks(replyTimeout);
        main.postDelayed(replyTimeout, REPLY_TIMEOUT_MS);
    }

    private void onReplyTimeout() {
        if (waitingFor == null) return;
        boolean wasSend = waitingFor.equals(BandLink.SAVED);
        waitingFor = null;
        showResult((wasSend ? (erasing ? "The erase request was sent, but the band did not confirm. "
                : "The accounts were sent, but the band did not confirm. ")
                : "The band did not answer. ")
                + "Make sure Band OTP is open on the band, then try again.", COLOR_ERROR);
    }

    private void onReply(JSONObject reply) {
        String type = reply.optString("type");
        if (waitingFor == null) return;
        if (type.equals(BandLink.ERROR)) {
            finishWaiting();
            showResult("The band reported an error: " + reply.optString("reason"), COLOR_ERROR);
        } else if (type.equals(waitingFor)) {
            finishWaiting();
            int n = reply.optInt("count");
            if (type.equals(BandLink.SAVED)) {
                showResult(n == 0 ? "Done. The band holds no accounts now."
                        : "Done. The band saved " + n + " accounts.", COLOR_OK);
            }
            else showResult("Link works. The band currently holds " + n + " accounts.", COLOR_OK);
        }
    }

    private void finishWaiting() {
        waitingFor = null;
        main.removeCallbacks(replyTimeout);
    }

    // ---- Backup file ------------------------------------------------------------------------

    private void chooseFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        pickingFile = true;
        startActivityForResult(intent, PICK_FILE);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PICK_FILE) pickingFile = false;
        if (request != PICK_FILE || result != RESULT_OK || data == null || data.getData() == null) return;
        try {
            TwoFasBackup backup = new TwoFasBackup(readText(data.getData()));
            if (backup.isEncrypted()) askPassword(backup);
            else load(backup, null);
        } catch (Exception e) {
            showFileError("This is not a 2FAS backup file.");
        }
    }

    private String readText(Uri uri) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
                if (out.size() > MAX_FILE_BYTES) throw new Exception("File too large");
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private void askPassword(TwoFasBackup backup) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint("Backup password");
        new AlertDialog.Builder(this)
                .setTitle("This backup is password-protected")
                .setView(input)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Open", (d, w) -> {
                    char[] password = new char[input.length()];
                    input.getText().getChars(0, input.length(), password, 0);
                    load(backup, password);
                })
                .show();
    }

    private void load(TwoFasBackup backup, char[] password) {
        try {
            TwoFasBackup.Result result = backup.read(password);
            accounts = new ArrayList<>(result.accounts);
            skipped = result.skipped;
            showAccounts();
        } catch (TwoFasBackup.WrongPasswordException e) {
            showFileError("Wrong password.");
        } catch (Exception e) {
            showFileError("Could not read this backup file.");
        } finally {
            if (password != null) java.util.Arrays.fill(password, '\0');
        }
        updateButtons();
    }

    /** Shows the loaded accounts, each with a Remove button, then the entries the file had but the band cannot use. */
    private void showAccounts() {
        fileText.setTextColor(COLOR_TEXT);
        fileText.setText(accounts.size() + " accounts to send"
                + (skipped.isEmpty() ? "" : ", " + skipped.size() + " skipped"));

        listBox.removeAllViews();
        for (Account account : accounts) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);

            TextView name = text(account.label(), 14, COLOR_TEXT);
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));

            TextView remove = new TextView(this);
            remove.setText("Remove");
            remove.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            remove.setTypeface(Typeface.DEFAULT_BOLD);
            remove.setTextColor(COLOR_ERROR);
            remove.setGravity(Gravity.CENTER);
            remove.setBackground(rounded(0xFF2A2D2F, 18));
            remove.setPadding(dp(14), 0, dp(14), 0);
            remove.setOnClickListener(v -> removeAccount(account));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(36));
            lp.leftMargin = dp(8);
            row.addView(remove, lp);

            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
            rowLp.topMargin = dp(6);
            listBox.addView(row, rowLp);
        }
        listBox.setVisibility(accounts.isEmpty() ? View.GONE : View.VISIBLE);

        StringBuilder list = new StringBuilder();
        if (!skipped.isEmpty()) {
            list.append("Skipped:\n");
            for (String line : skipped) list.append(line).append('\n');
        }
        listText.setText(list.toString().trim());
        listText.setVisibility(list.length() == 0 ? View.GONE : View.VISIBLE);
        updateButtons();
    }

    /** Takes one account out of the list to send. Sending replaces the band's list, so it disappears there too. */
    private void removeAccount(Account account) {
        accounts.remove(account);
        showAccounts();
    }

    private void showFileError(String message) {
        accounts = new ArrayList<>();
        skipped = new ArrayList<>();
        fileText.setTextColor(COLOR_ERROR);
        fileText.setText(message);
        listBox.removeAllViews();
        listBox.setVisibility(View.GONE);
        listText.setVisibility(View.GONE);
        updateButtons();
    }

    // ---- UI ---------------------------------------------------------------------------------

    private void updateButtons() {
        boolean hasBand = band.hasBand();
        setEnabled(grantButton, hasBand && !permissionGranted);
        grantButton.setVisibility(permissionGranted ? View.GONE : View.VISIBLE);
        setEnabled(openButton, hasBand && permissionGranted);
        setEnabled(testButton, hasBand && permissionGranted);
        setEnabled(sendButton, hasBand && permissionGranted && !accounts.isEmpty());
        sendButton.setText(accounts.isEmpty() ? "Send to band" : "Send " + accounts.size() + " accounts to band");
        setEnabled(eraseButton, hasBand && permissionGranted);
    }

    private void showResult(String message, int color) {
        resultText.setTextColor(color);
        resultText.setText(message);
    }

    private View buildUi() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        column.setPadding(pad, pad, pad, pad);

        TextView title = text("Band OTP", 28, COLOR_TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        column.addView(title);
        column.addView(text("Copies the accounts from a 2FAS backup file to your band. "
                + "Nothing is stored on this phone, and this app has no internet access.", 14, COLOR_DIM));

        LinearLayout bandCard = card(column, "1. Band");
        bandText = text("Band: –", 15, COLOR_TEXT);
        permissionText = text("Permission: –", 15, COLOR_TEXT);
        bandAppText = text("Band app: –", 15, COLOR_TEXT);
        bandCard.addView(bandText);
        bandCard.addView(permissionText);
        bandCard.addView(bandAppText);
        grantButton = button(bandCard, "Grant permission", false, v -> grantPermission());
        openButton = button(bandCard, "Open Band OTP on the band", false, v -> openBandApp());
        testButton = button(bandCard, "Test the link", false, v -> testLink());
        button(bandCard, "Refresh", false, v -> refreshBand());

        LinearLayout fileCard = card(column, "2. 2FAS backup");
        fileCard.addView(text("In 2FAS: Settings › 2FAS Backup › Export to file.", 14, COLOR_DIM));
        fileText = text("No file chosen", 15, COLOR_TEXT);
        fileCard.addView(fileText);
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setVisibility(View.GONE);
        fileCard.addView(listBox);
        listText = text("", 14, COLOR_DIM);
        listText.setVisibility(View.GONE);
        fileCard.addView(listText);
        button(fileCard, "Choose backup file", false, v -> chooseFile());

        LinearLayout sendCard = card(column, "3. Send");
        sendCard.addView(text("Keep Band OTP open on the band while sending. "
                + "The band's current list is replaced, so accounts you removed above disappear from the band too.",
                14, COLOR_DIM));
        sendButton = button(sendCard, "Send to band", true, v -> sendToBand());
        eraseButton = button(sendCard, "Erase all accounts on the band", false, v -> confirmEraseBand());
        eraseButton.setTextColor(COLOR_ERROR);
        resultText = text("", 15, COLOR_DIM);
        sendCard.addView(resultText);

        column.addView(text("Afterwards, delete the exported backup file if it has no password.", 13, COLOR_DIM));

        LinearLayout lockCard = card(column, "App lock");
        lockStatusText = text("", 14, COLOR_DIM);
        lockCard.addView(lockStatusText);
        setPinButton = button(lockCard, "Set a PIN", false, v -> changePin());
        fingerprintButton = button(lockCard, "Turn on fingerprint unlock", false, v -> toggleFingerprint());
        removePinButton = button(lockCard, "Remove PIN", false, v -> removePin());
        removePinButton.setTextColor(COLOR_ERROR);

        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(column);
        return scroll;
    }

    private LinearLayout card(LinearLayout parent, String heading) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        card.setPadding(pad, pad, pad, pad);
        card.setBackground(rounded(COLOR_CARD, 20));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(16);
        parent.addView(card, lp);

        TextView title = text(heading, 17, COLOR_ACCENT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(title);
        return card;
    }

    private TextView text(String value, int sp, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        view.setPadding(0, dp(4), 0, dp(4));
        return view;
    }

    private TextView button(LinearLayout parent, String label, boolean primary, View.OnClickListener onClick) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setGravity(Gravity.CENTER);
        view.setTextColor(primary ? 0xFF00281D : COLOR_TEXT);
        view.setBackground(rounded(primary ? COLOR_ACCENT : 0xFF2A2D2F, 24));
        view.setOnClickListener(onClick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(48));
        lp.topMargin = dp(10);
        parent.addView(view, lp);
        return view;
    }

    private static void setEnabled(TextView button, boolean enabled) {
        button.setEnabled(enabled);
        button.setAlpha(enabled ? 1f : 0.4f);
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radiusDp));
        return shape;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
