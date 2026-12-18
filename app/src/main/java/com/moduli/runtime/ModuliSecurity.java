package com.moduli.runtime;

import android.app.Activity;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.webkit.WebView;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Bridge handlers for biometricAuth, secureSet, secureGet, secureDelete. Call from the existing postMessage dispatcher. */
public final class ModuliSecurity {
    private static final String KEYSTORE = "AndroidKeyStore", ALIAS = "moduli_vault_v1";
    private final Activity activity; private final WebView web;
    public ModuliSecurity(Activity a, WebView w) { activity = a; web = w; }

    private void emit(String event, JSONObject detail) {
        final String js = "window.dispatchEvent(new CustomEvent('" + event + "',{detail:" + detail + "}))";
        activity.runOnUiThread(() -> web.evaluateJavascript(js, null));
    }

    /** {type:'biometricAuth', id, title, allowDeviceCredential} -> event 'moduli-biometric-result' {id, ok, strength?, code?, error?} */
    public void biometricAuth(JSONObject msg) {
        final String id = msg.optString("id");
        final boolean cred = msg.optBoolean("allowDeviceCredential", true);
        int auth = BiometricManager.Authenticators.BIOMETRIC_STRONG
                | (cred && Build.VERSION.SDK_INT >= 30 ? BiometricManager.Authenticators.DEVICE_CREDENTIAL : 0);
        int can = BiometricManager.from(activity).canAuthenticate(auth);
        if (can != BiometricManager.BIOMETRIC_SUCCESS) {
            String code = can == BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE ? "NO_HARDWARE"
                    : can == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ? "NOT_ENROLLED"
                    : can == BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE ? "HW_UNAVAILABLE" : "UNSUPPORTED";
            emit("moduli-biometric-result", json(id, false, null, code, "Biometric authentication is unavailable: " + code));
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                // The Keystore key only works after Android has authenticated the user.
                final Cipher cipher = authCipher(auth);
                BiometricPrompt.PromptInfo.Builder info = new BiometricPrompt.PromptInfo.Builder()
                        .setTitle(msg.optString("title", "Confirm it is you")).setAllowedAuthenticators(auth);
                if ((auth & BiometricManager.Authenticators.DEVICE_CREDENTIAL) == 0) info.setNegativeButtonText("Cancel");
                new BiometricPrompt((androidx.fragment.app.FragmentActivity) activity, ContextCompat.getMainExecutor(activity),
                    new BiometricPrompt.AuthenticationCallback() {
                        @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                            try {
                                r.getCryptoObject().getCipher().doFinal(id.getBytes(StandardCharsets.UTF_8));
                                emit("moduli-biometric-result", json(id, true, r.getAuthenticationType() == BiometricPrompt.AUTHENTICATION_RESULT_TYPE_DEVICE_CREDENTIAL ? "device credential" : "biometric", null, null));
                            } catch (Exception e) {
                                emit("moduli-biometric-result", json(id, false, null, "KEYSTORE", "Android Keystore rejected the authentication."));
                            }
                        }
                        @Override public void onAuthenticationError(int code, CharSequence s) {
                            emit("moduli-biometric-result", json(id, false, null, code == BiometricPrompt.ERROR_USER_CANCELED || code == BiometricPrompt.ERROR_NEGATIVE_BUTTON ? "CANCELED" : code == BiometricPrompt.ERROR_LOCKOUT || code == BiometricPrompt.ERROR_LOCKOUT_PERMANENT ? "LOCKED_OUT" : "ERROR_" + code, s.toString()));
                        }
                    }).authenticate(info.build(), new BiometricPrompt.CryptoObject(cipher));
            } catch (Exception e) {
                emit("moduli-biometric-result", json(id, false, null, "KEYSTORE", String.valueOf(e.getMessage())));
            }
        });
    }

    private static Cipher authCipher(int auth) throws Exception {
        // One key per authenticator set, so the key's rules always match the prompt.
        boolean credential = (auth & BiometricManager.Authenticators.DEVICE_CREDENTIAL) != 0;
        String alias = credential ? "moduli_auth_any_v1" : "moduli_auth_bio_v1";
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        try {
            cipher.init(Cipher.ENCRYPT_MODE, authKey(alias, credential));
        } catch (KeyPermanentlyInvalidatedException e) {
            // Enrolled fingerprints or the screen lock changed: replace the key.
            KeyStore ks = KeyStore.getInstance(KEYSTORE); ks.load(null); ks.deleteEntry(alias);
            cipher.init(Cipher.ENCRYPT_MODE, authKey(alias, credential));
        }
        return cipher;
    }

    private static SecretKey authKey(String alias, boolean credential) throws Exception {
        KeyStore ks = KeyStore.getInstance(KEYSTORE); ks.load(null);
        if (ks.containsAlias(alias)) return (SecretKey) ks.getKey(alias, null);
        KeyGenParameterSpec.Builder spec = new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).setUserAuthenticationRequired(true);
        if (Build.VERSION.SDK_INT >= 30) spec.setUserAuthenticationParameters(0,
                KeyProperties.AUTH_BIOMETRIC_STRONG | (credential ? KeyProperties.AUTH_DEVICE_CREDENTIAL : 0));
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        g.init(spec.build());
        return g.generateKey();
    }

    /** {type:'secureSet', id, key, value} / {type:'secureGet', id, key} / {type:'secureDelete', id, key} -> event 'moduli-secure-result' {id, ok, value?, error?} */
    public void secure(String op, JSONObject msg) {
        String id = msg.optString("id"), key = "moduli.secure." + msg.optString("key");
        try {
            android.content.SharedPreferences sp = activity.getSharedPreferences("moduli_secure", 0);
            JSONObject out = new JSONObject().put("id", id).put("ok", true);
            if (op.equals("secureSet")) {
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key());
                byte[] ct = c.doFinal(msg.optString("value").getBytes(StandardCharsets.UTF_8));
                sp.edit().putString(key, Base64.encodeToString(c.getIV(), 2) + ":" + Base64.encodeToString(ct, 2)).apply();
            } else if (op.equals("secureGet")) {
                String v = sp.getString(key, null); if (v == null) throw new IllegalStateException("NOT_FOUND");
                String[] p = v.split(":"); Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(p[0], 2)));
                out.put("value", new String(c.doFinal(Base64.decode(p[1], 2)), StandardCharsets.UTF_8));
            } else sp.edit().remove(key).apply();
            emit("moduli-secure-result", out);
        } catch (Exception e) {
            try { emit("moduli-secure-result", new JSONObject().put("id", id).put("ok", false).put("error", String.valueOf(e.getMessage()))); } catch (Exception ignored) {}
        }
    }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance(KEYSTORE); ks.load(null);
        if (ks.containsAlias(ALIAS)) return (SecretKey) ks.getKey(ALIAS, null);
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return g.generateKey();
    }
    private static JSONObject json(String id, boolean ok, String strength, String code, String err) {
        try { JSONObject o = new JSONObject().put("id", id).put("ok", ok); if (strength != null) o.put("strength", strength);
              if (code != null) o.put("code", code); if (err != null) o.put("error", err); return o; } catch (Exception e) { return new JSONObject(); }
    }
}
