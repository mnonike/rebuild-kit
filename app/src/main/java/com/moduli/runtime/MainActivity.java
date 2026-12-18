package com.moduli.runtime;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.ClipboardManager;
import android.content.ClipData;
import android.content.pm.PackageManager;
import android.content.Intent;
import android.content.ContentUris;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.util.Base64;
import android.util.Size;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.PermissionRequest;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.os.Build;
import android.os.Vibrator;
import android.os.VibrationEffect;
import android.provider.ContactsContract;
import android.provider.MediaStore;
import android.database.Cursor;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.splashscreen.SplashScreen;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import org.json.JSONObject;
import java.util.Collections;

public class MainActivity extends AppCompatActivity {
    private static final String LOCAL_HOST = "appassets.androidplatform.net";
    private String launchUrl = "https://appassets.androidplatform.net/assets/index.html";
    private final java.util.HashSet<String> requestedPermissions = new java.util.HashSet<>();
    private boolean webCamera = false;
    private boolean webMicrophone = false;
    private boolean webLocation = false;
    private boolean webPreciseLocation = false;
    private boolean allowPicker = false;
    private boolean allowMediaLibrary = false;
    private JSONObject pendingMediaRequest;
    private static final int MODULI_MEDIA_PERMISSION_REQUEST = 7416;
    private boolean allowContactsPicker = false;
    private boolean allowPermissionStatus = false;
    private boolean allowNotifications = false;
    private boolean allowShare = false;
    private boolean allowClipboard = false;
    private boolean allowHaptics = false;
    private WebView webView;
    private ModuliSecurity security;
    private ValueCallback<Uri[]> pendingFiles;
    private ActivityResultLauncher<Intent> chooser;
    private ActivityResultLauncher<Intent> contactChooser;
    private PermissionRequest pendingWebPermission;
    private String pendingGeoOrigin;
    private android.webkit.GeolocationPermissions.Callback pendingGeoCallback;
    private static final int MODULI_PERMISSION_REQUEST = 7412;
    private static final int MODULI_NOTIFICATION_REQUEST = 7414;
    private static final int MODULI_FINE_LOCATION_REQUEST = 7415;
    private static final int MODULI_MANUAL_PERMISSION_REQUEST = 7417;
    private boolean manualPermissionRequestPending = false;
    private String pendingReminderTitle;
    private long pendingReminderAt;
    private boolean pendingGeoPrecise;
    private boolean isTrustedOrigin(Uri origin) {
        if (origin == null || !"https".equalsIgnoreCase(origin.getScheme())) return false;
        String host = origin.getHost(); int port = origin.getPort() < 0 ? 443 : origin.getPort();
        return LOCAL_HOST.equals(host) && port == 443;
    }

    private void loadRuntimeConfig() {
        try (java.io.InputStream input = getAssets().open("moduli-runtime-config.json")) {
            java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[4096]; int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            JSONObject config = new JSONObject(new String(output.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
            org.json.JSONArray declared = config.optJSONArray("permissions");
            if (declared != null) for (int i = 0; i < declared.length(); i++) requestedPermissions.add(declared.optString(i));
            JSONObject features = config.optJSONObject("features");
            if (features != null) {
                webCamera = features.optBoolean("camera", false); webMicrophone = features.optBoolean("microphone", false);
                webLocation = features.optBoolean("location", false); webPreciseLocation = features.optBoolean("preciseLocation", false);
                allowPicker = features.optBoolean("filePicker", false);
                allowMediaLibrary = features.optBoolean("mediaLibrary", false);
                allowContactsPicker = features.optBoolean("contactsPicker", false);
                allowPermissionStatus = features.optBoolean("permissionStatus", false);
                allowNotifications = features.optBoolean("notifications", false);
                allowShare = features.optBoolean("share", false);
                allowClipboard = features.optBoolean("clipboard", false);
                allowHaptics = features.optBoolean("haptics", false);
            }
        } catch (Exception ignored) { }
    }

    @Override protected void onCreate(Bundle state) {
        SplashScreen.installSplashScreen(this);
        super.onCreate(state);
        setContentView(R.layout.activity_main);
        loadRuntimeConfig();
        chooser = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (pendingFiles != null) {
                pendingFiles.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.getResultCode(), result.getData()));
                pendingFiles = null;
            }
        });
        contactChooser = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            JSONObject contact = new JSONObject();
            try {
                Uri selected = result.getResultCode() == RESULT_OK && result.getData() != null ? result.getData().getData() : null;
                if (selected == null) { contact.put("cancelled", true); dispatchNativeEvent("moduli-contact-result", contact); return; }
                String name = "Selected contact"; String phone = ""; String email = "";
                try (Cursor c = getContentResolver().query(selected, new String[]{ContactsContract.Contacts.DISPLAY_NAME}, null, null, null)) {
                    if (c != null && c.moveToFirst()) { int ix = c.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME); if (ix >= 0 && c.getString(ix) != null) name = c.getString(ix); }
                }
                String contactId = null;
                try (Cursor c = getContentResolver().query(selected, new String[]{ContactsContract.Contacts._ID}, null, null, null)) { if (c != null && c.moveToFirst()) { int ix = c.getColumnIndex(ContactsContract.Contacts._ID); if (ix >= 0) contactId = c.getString(ix); } }
                if (contactId != null) {
                    try (Cursor c = getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, new String[]{ContactsContract.CommonDataKinds.Phone.NUMBER}, ContactsContract.CommonDataKinds.Phone.CONTACT_ID + "=?", new String[]{contactId}, null)) {
                        if (c != null && c.moveToFirst()) { int ix = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER); if (ix >= 0 && c.getString(ix) != null) phone = c.getString(ix); }
                    }
                    try (Cursor c = getContentResolver().query(ContactsContract.CommonDataKinds.Email.CONTENT_URI, new String[]{ContactsContract.CommonDataKinds.Email.ADDRESS}, ContactsContract.CommonDataKinds.Email.CONTACT_ID + "=?", new String[]{contactId}, null)) {
                        if (c != null && c.moveToFirst()) { int ix = c.getColumnIndex(ContactsContract.CommonDataKinds.Email.ADDRESS); if (ix >= 0 && c.getString(ix) != null) email = c.getString(ix); }
                    }
                }
                contact.put("name", name); contact.put("phone", phone); contact.put("email", email); contact.put("uri", selected.toString());
            } catch (Exception error) { try { contact.put("error", error.getMessage() == null ? "Could not read the selected contact." : error.getMessage()); } catch (Exception ignored) { } }
            dispatchNativeEvent("moduli-contact-result", contact);
        });
        if (Build.VERSION.SDK_INT >= 26) { NotificationManager nm = getSystemService(NotificationManager.class); nm.createNotificationChannel(new NotificationChannel("moduli_reminders", "Reminders", NotificationManager.IMPORTANCE_DEFAULT)); }
        webView = findViewById(R.id.webview);
        security = new ModuliSecurity(this, webView);
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(webView, "ModuliNative", Collections.singleton("https://appassets.androidplatform.net"),
                (view, message, sourceOrigin, isMainFrame, replyProxy) -> {
                    if (!isMainFrame || !isTrustedOrigin(sourceOrigin)) return;
                    handleNativeMessage(message.getData());
                });
        }
        webView.setBackgroundColor(Color.parseColor(getString(R.string.app_background)));
        getWindow().setStatusBarColor(Color.parseColor(getString(R.string.status_bar_color)));
        getWindow().setNavigationBarColor(Color.parseColor(getString(R.string.nav_bar_color)));
        if (getString(R.string.status_bar_style).equals("dark"))
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
            .build();
        WebSettings settings = webView.getSettings();
        if (Build.VERSION.SDK_INT >= 26) settings.setSafeBrowsingEnabled(true);
        settings.setJavaScriptEnabled(true);
        settings.setGeolocationEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(allowPicker || allowMediaLibrary);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        WebView.setWebContentsDebuggingEnabled((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0);
        webView.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return loader.shouldInterceptRequest(request.getUrl());
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri url = request.getUrl();
                if (isTrustedOrigin(url)) return false;
                String scheme = url.getScheme();
                if ("https".equals(scheme) || "http".equals(scheme) || "mailto".equals(scheme) || "tel".equals(scheme)) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, url)); } catch (ActivityNotFoundException ignored) { }
                }
                return true;
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onJsPrompt(WebView view, String origin, String message, String defaultValue, android.webkit.JsPromptResult result) {
                if (isTrustedOrigin(Uri.parse(origin)) && message != null && message.startsWith("moduli:")) {
                    handleNativeMessage(message.substring("moduli:".length()));
                    result.confirm();
                    return true;
                }
                return super.onJsPrompt(view, origin, message, defaultValue, result);
            }
            @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (!allowPicker) { callback.onReceiveValue(null); return false; }
                if (pendingFiles != null) pendingFiles.onReceiveValue(null);
                pendingFiles = callback;
                try { chooser.launch(params.createIntent()); return true; }
                catch (ActivityNotFoundException error) { pendingFiles = null; callback.onReceiveValue(null); return false; }
            }
            @Override public void onPermissionRequestCanceled(PermissionRequest request) {
                if (pendingWebPermission == request) pendingWebPermission = null;
            }
            @Override public void onPermissionRequest(PermissionRequest request) {
                runOnUiThread(() -> {
                    if (!isTrustedOrigin(request.getOrigin())) { request.deny(); return; }
                    java.util.ArrayList<String> needed = new java.util.ArrayList<>();
                    java.util.ArrayList<String> allowed = new java.util.ArrayList<>();
                    for (String resource : request.getResources()) {
                        if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource) && webCamera) { allowed.add(resource); if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.CAMERA); }
                        else if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource) && webMicrophone) { allowed.add(resource); if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.RECORD_AUDIO); }
                        else { request.deny(); return; }
                    }
                    if (allowed.isEmpty()) { request.deny(); return; }
                    if (needed.isEmpty()) { request.grant(allowed.toArray(new String[0])); return; }
                                        pendingWebPermission = request;
                    requestPermissions(needed.toArray(new String[0]), MODULI_PERMISSION_REQUEST);
                });
            }
            @Override public void onGeolocationPermissionsShowPrompt(String origin, android.webkit.GeolocationPermissions.Callback callback) {
                if (!webLocation || !isTrustedOrigin(Uri.parse(origin))) { callback.invoke(origin, false, false); return; }
                pendingGeoOrigin = origin; pendingGeoCallback = callback; pendingGeoPrecise = false;
                boolean coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
                boolean fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
                if (coarse || fine) { callback.invoke(origin, true, false); pendingGeoCallback = null; pendingGeoOrigin = null; }
                else requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION}, MODULI_PERMISSION_REQUEST + 1);
                        }
        });
        webView.loadUrl(launchUrl);
    }
    private void dispatchNativeEvent(String eventName, JSONObject detail) {
        if (webView == null) return;
        String script = "window.dispatchEvent(new CustomEvent(" + JSONObject.quote(eventName) + ",{detail:" + detail.toString() + "}))";
        webView.evaluateJavascript(script, null);
    }
    private String normalizePermissionId(String raw) {
        if (raw == null) return "";
        String value = raw.trim();
        if (value.startsWith("android.permission.")) value = value.substring("android.permission.".length());
        return value.matches("[A-Z0-9_]+") ? value : "";
    }
    private boolean isDeclaredPermissionInManifest(String id) {
        if (id == null || id.isEmpty() || !requestedPermissions.contains(id)) return false;
        String fullName = "android.permission." + id;
        try {
            android.content.pm.PackageInfo info;
            if (Build.VERSION.SDK_INT >= 33) {
                info = getPackageManager().getPackageInfo(getPackageName(), PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS));
            } else {
                info = getPackageManager().getPackageInfo(getPackageName(), PackageManager.GET_PERMISSIONS);
            }
            if (info.requestedPermissions != null) for (String declared : info.requestedPermissions) if (fullName.equals(declared)) return true;
        } catch (Exception ignored) { }
        return false;
    }
    private boolean isApplicablePermission(String id) {
        if ("POST_NOTIFICATIONS".equals(id) && Build.VERSION.SDK_INT < 33) return false;
        if (("READ_MEDIA_IMAGES".equals(id) || "READ_MEDIA_VIDEO".equals(id) || "READ_MEDIA_AUDIO".equals(id)) && Build.VERSION.SDK_INT < 33) return false;
        if ("READ_MEDIA_VISUAL_USER_SELECTED".equals(id) && Build.VERSION.SDK_INT < 34) return false;
        if ("READ_EXTERNAL_STORAGE".equals(id) && Build.VERSION.SDK_INT >= 33) return false;
        if ("BLUETOOTH_CONNECT".equals(id) && Build.VERSION.SDK_INT < 31) return false;
        if ("ACTIVITY_RECOGNITION".equals(id) && Build.VERSION.SDK_INT < 29) return false;
        return true;
    }
    private boolean isRuntimePermission(String id) {
        if ("CAMERA".equals(id) || "RECORD_AUDIO".equals(id) || "ACCESS_COARSE_LOCATION".equals(id) || "ACCESS_FINE_LOCATION".equals(id) || "READ_CONTACTS".equals(id) || "READ_CALENDAR".equals(id) || "CALL_PHONE".equals(id)) return true;
        if ("POST_NOTIFICATIONS".equals(id)) return Build.VERSION.SDK_INT >= 33;
        if ("READ_EXTERNAL_STORAGE".equals(id)) return Build.VERSION.SDK_INT <= 32;
        if ("READ_MEDIA_IMAGES".equals(id) || "READ_MEDIA_VIDEO".equals(id) || "READ_MEDIA_AUDIO".equals(id)) return Build.VERSION.SDK_INT >= 33;
        if ("READ_MEDIA_VISUAL_USER_SELECTED".equals(id)) return Build.VERSION.SDK_INT >= 34;
        if ("BLUETOOTH_CONNECT".equals(id)) return Build.VERSION.SDK_INT >= 31;
        if ("ACTIVITY_RECOGNITION".equals(id)) return Build.VERSION.SDK_INT >= 29;
        return false;
    }
    private String permissionState(String id) {
        if (!isDeclaredPermissionInManifest(id)) return "not requested";
        // Android 12 and older use READ_EXTERNAL_STORAGE for all shared media types.
        if (Build.VERSION.SDK_INT < 33 && ("READ_MEDIA_IMAGES".equals(id) || "READ_MEDIA_VIDEO".equals(id) || "READ_MEDIA_AUDIO".equals(id))) {
            if (!isDeclaredPermissionInManifest("READ_EXTERNAL_STORAGE")) return "not requested";
            return checkSelfPermission("android.permission.READ_EXTERNAL_STORAGE") == PackageManager.PERMISSION_GRANTED ? "granted" : "denied";
        }
        // Before Android 12, Bluetooth discovery/connect does not use BLUETOOTH_CONNECT runtime permission.
        if ("BLUETOOTH_CONNECT".equals(id) && Build.VERSION.SDK_INT < 31) {
            return isDeclaredPermissionInManifest("BLUETOOTH") ? "granted" : "not applicable";
        }
        if (!isApplicablePermission(id)) return "not applicable";
        if ("ACCESS_FINE_LOCATION".equals(id) && checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") != PackageManager.PERMISSION_GRANTED && isDeclaredPermissionInManifest("ACCESS_COARSE_LOCATION") && checkSelfPermission("android.permission.ACCESS_COARSE_LOCATION") == PackageManager.PERMISSION_GRANTED) return "selected";
        // A full image/video grant takes precedence when both Android 14 grants are present.
        if (("READ_MEDIA_IMAGES".equals(id) || "READ_MEDIA_VIDEO".equals(id)) && Build.VERSION.SDK_INT >= 34 && checkSelfPermission("android.permission." + id) == PackageManager.PERMISSION_GRANTED) return "granted";
        // Android 14 selected-only access is a valid limited grant, not a denial.
        if (("READ_MEDIA_IMAGES".equals(id) || "READ_MEDIA_VIDEO".equals(id)) && Build.VERSION.SDK_INT >= 34 && isDeclaredPermissionInManifest("READ_MEDIA_VISUAL_USER_SELECTED") && checkSelfPermission("android.permission.READ_MEDIA_VISUAL_USER_SELECTED") == PackageManager.PERMISSION_GRANTED) return "selected";
        return checkSelfPermission("android.permission." + id) == PackageManager.PERMISSION_GRANTED ? "granted" : "denied";
    }
    private void dispatchPermissionStatus(String rawList) {
        JSONObject status = new JSONObject();
        try {
            java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>();
            if (rawList == null || rawList.trim().isEmpty()) ids.addAll(requestedPermissions);
            else for (String item : rawList.split(",")) { String id = normalizePermissionId(item); if (!id.isEmpty()) ids.add(id); }
            for (String id : ids) status.put("android.permission." + id, permissionState(id));
            dispatchNativeEvent("moduli-status", status);
        } catch (Exception ignored) { }
    }
    private void requestDeclaredPermissions(String rawList) {
        if (manualPermissionRequestPending) return;
        java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>();
        if (rawList == null || rawList.trim().isEmpty()) ids.addAll(requestedPermissions);
        else for (String item : rawList.split(",")) { String id = normalizePermissionId(item); if (!id.isEmpty()) ids.add(id); }
        ArrayList<String> needed = new ArrayList<>();
        for (String id : ids) {
            if (!isDeclaredPermissionInManifest(id)) continue;
            if (Build.VERSION.SDK_INT < 33 && ("READ_MEDIA_IMAGES".equals(id) || "READ_MEDIA_VIDEO".equals(id) || "READ_MEDIA_AUDIO".equals(id))) {
                if (isDeclaredPermissionInManifest("READ_EXTERNAL_STORAGE") && checkSelfPermission("android.permission.READ_EXTERNAL_STORAGE") != PackageManager.PERMISSION_GRANTED && !needed.contains("android.permission.READ_EXTERNAL_STORAGE")) needed.add("android.permission.READ_EXTERNAL_STORAGE");
                continue;
            }
            if (!isApplicablePermission(id) || !isRuntimePermission(id)) continue;
            String fullName = "android.permission." + id;
            if (checkSelfPermission(fullName) != PackageManager.PERMISSION_GRANTED && !needed.contains(fullName)) needed.add(fullName);
        }
        if (needed.isEmpty()) {
            dispatchPermissionStatus(rawList);
            dispatchNativeEvent("moduli-permissions-changed", new JSONObject());
            return;
        }
        manualPermissionRequestPending = true;
        requestPermissions(needed.toArray(new String[0]), MODULI_MANUAL_PERMISSION_REQUEST);
    }
    private void scheduleReminderNow(String title, long at) {
        Intent intent = new Intent(this, ReminderReceiver.class).putExtra("title", title).putExtra("body", "Your scheduled reminder is due.").putExtra("id", (int)(at % Integer.MAX_VALUE));
        PendingIntent pi = PendingIntent.getBroadcast(this, (int)(at % Integer.MAX_VALUE), intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        AlarmManager alarms = (AlarmManager)getSystemService(ALARM_SERVICE);
        if (alarms != null) alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, Math.max(System.currentTimeMillis()+1000, at), pi);
    }
    private boolean hasMediaPermission(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }
    private boolean wantsMediaType(String types, String kind) {
        String normalized = "," + (types == null ? "all" : types.toLowerCase(java.util.Locale.ROOT).replace(" ", "")) + ",";
        return normalized.contains(",all,") || normalized.contains("," + kind + ",");
    }
    private String mediaPermissionState(String kind) {
        if (Build.VERSION.SDK_INT < 33) return hasMediaPermission("android.permission.READ_EXTERNAL_STORAGE") ? "full" : "denied";
        if ("audio".equals(kind)) return hasMediaPermission("android.permission.READ_MEDIA_AUDIO") ? "full" : "denied";
        String full = "images".equals(kind) ? "android.permission.READ_MEDIA_IMAGES" : "android.permission.READ_MEDIA_VIDEO";
        // Android 14 can report compatibility grants for READ_MEDIA_IMAGES/VIDEO
        // while access is actually limited to user-selected media. Check the
        // explicit selected-media grant first so the UI reports partial access.
        if (Build.VERSION.SDK_INT >= 34 && hasMediaPermission("android.permission.READ_MEDIA_VISUAL_USER_SELECTED")) return "selected";
        if (hasMediaPermission(full)) return "full";
        return "denied";
    }
    private void beginMediaLibrary(JSONObject request) {
        if (!allowMediaLibrary) {
            JSONObject failure = new JSONObject();
            try { failure.put("id", request.optString("id")); failure.put("ok", false); failure.put("error", "This app was not built with the Media Library component enabled."); } catch (Exception ignored) { }
            dispatchNativeEvent(request.optString("eventName", "moduli-media-result"), failure); return;
        }
        try { pendingMediaRequest = new JSONObject(request.toString()); } catch (Exception ignored) { pendingMediaRequest = request; }
        String types = request.optString("mediaTypes", "all");
        boolean reselect = request.optBoolean("reselect", false);
        ArrayList<String> needed = new ArrayList<>();
        if (Build.VERSION.SDK_INT < 33) {
            if (!hasMediaPermission("android.permission.READ_EXTERNAL_STORAGE")) needed.add("android.permission.READ_EXTERNAL_STORAGE");
        } else {
            if (wantsMediaType(types, "images")) {
                boolean partial = "selected".equals(mediaPermissionState("images"));
                if (!hasMediaPermission("android.permission.READ_MEDIA_IMAGES") || (reselect && partial)) needed.add("android.permission.READ_MEDIA_IMAGES");
                if (Build.VERSION.SDK_INT >= 34 && (!hasMediaPermission("android.permission.READ_MEDIA_VISUAL_USER_SELECTED") || (reselect && partial))) needed.add("android.permission.READ_MEDIA_VISUAL_USER_SELECTED");
            }
            if (wantsMediaType(types, "videos")) {
                boolean partial = "selected".equals(mediaPermissionState("videos"));
                if (!hasMediaPermission("android.permission.READ_MEDIA_VIDEO") || (reselect && partial)) needed.add("android.permission.READ_MEDIA_VIDEO");
                if (Build.VERSION.SDK_INT >= 34 && (!hasMediaPermission("android.permission.READ_MEDIA_VISUAL_USER_SELECTED") || (reselect && partial)) && !needed.contains("android.permission.READ_MEDIA_VISUAL_USER_SELECTED")) needed.add("android.permission.READ_MEDIA_VISUAL_USER_SELECTED");
            }
            if (wantsMediaType(types, "audio") && !hasMediaPermission("android.permission.READ_MEDIA_AUDIO")) needed.add("android.permission.READ_MEDIA_AUDIO");
        }
        if (!needed.isEmpty()) requestPermissions(needed.toArray(new String[0]), MODULI_MEDIA_PERMISSION_REQUEST);
        else queryDeviceMedia(pendingMediaRequest);
    }
    private JSONObject queryMediaKind(String kind, int offset, int limit) throws Exception {
        JSONObject result = new JSONObject();
        org.json.JSONArray items = new org.json.JSONArray();
        result.put("kind", kind);
        String access = mediaPermissionState(kind);
        result.put("access", access);
        if ("denied".equals(access)) { result.put("total", 0); result.put("items", items); return result; }
        Uri collection;
        String[] projection;
        if ("images".equals(kind)) {
            collection = Build.VERSION.SDK_INT >= 29 ? MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
            projection = new String[]{"_id", MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT};
        } else if ("videos".equals(kind)) {
            collection = Build.VERSION.SDK_INT >= 29 ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            projection = new String[]{"_id", MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_ADDED, MediaStore.Video.VideoColumns.DURATION, MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT};
        } else {
            collection = Build.VERSION.SDK_INT >= 29 ? MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) : MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
            projection = new String[]{"_id", MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_ADDED, MediaStore.Audio.AudioColumns.DURATION, MediaStore.Audio.AudioColumns.ARTIST, MediaStore.Audio.AudioColumns.ALBUM};
        }
        String order = MediaStore.MediaColumns.DATE_ADDED + " DESC";
        try (Cursor cursor = getContentResolver().query(collection, projection, null, null, order)) {
            int total = cursor == null ? 0 : cursor.getCount();
            result.put("total", total);
            if (cursor == null || !cursor.moveToPosition(Math.max(0, offset))) { result.put("items", items); return result; }
            int idIx = cursor.getColumnIndex("_id"), nameIx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME), mimeIx = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE), sizeIx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE), dateIx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED);
            int durationIx = cursor.getColumnIndex(MediaStore.MediaColumns.DURATION), widthIx = cursor.getColumnIndex(MediaStore.MediaColumns.WIDTH), heightIx = cursor.getColumnIndex(MediaStore.MediaColumns.HEIGHT), artistIx = cursor.getColumnIndex(MediaStore.Audio.AudioColumns.ARTIST), albumIx = cursor.getColumnIndex(MediaStore.Audio.AudioColumns.ALBUM);
            int taken = 0;
            do {
                if (taken >= limit) break;
                long mediaId = idIx >= 0 ? cursor.getLong(idIx) : -1L;
                if (mediaId >= 0) {
                    Uri itemUri = ContentUris.withAppendedId(collection, mediaId);
                    JSONObject item = new JSONObject();
                    String name = nameIx >= 0 ? cursor.getString(nameIx) : null;
                    item.put("id", kind + ":" + mediaId);
                    item.put("kind", "images".equals(kind) ? "image" : ("videos".equals(kind) ? "video" : "audio"));
                    item.put("name", name == null || name.trim().isEmpty() ? ("Media " + mediaId) : name);
                    item.put("mime", mimeIx >= 0 ? cursor.getString(mimeIx) : "");
                    item.put("uri", itemUri.toString());
                    item.put("size", sizeIx >= 0 ? cursor.getLong(sizeIx) : 0L);
                    item.put("dateAdded", dateIx >= 0 ? cursor.getLong(dateIx) : 0L);
                    if (durationIx >= 0) item.put("durationMs", cursor.getLong(durationIx));
                    if (widthIx >= 0) item.put("width", cursor.getInt(widthIx));
                    if (heightIx >= 0) item.put("height", cursor.getInt(heightIx));
                    if (artistIx >= 0) item.put("artist", cursor.getString(artistIx));
                    if (albumIx >= 0) item.put("album", cursor.getString(albumIx));
                    if (!"audio".equals(kind) && Build.VERSION.SDK_INT >= 29) {
                        try {
                            Bitmap bitmap = getContentResolver().loadThumbnail(itemUri, new Size(220, 220), null);
                            if (bitmap != null) {
                                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                                bitmap.compress(Bitmap.CompressFormat.JPEG, 66, bytes);
                                item.put("thumbnail", "data:image/jpeg;base64," + Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP));
                                bitmap.recycle(); bytes.close();
                            }
                        } catch (Exception ignored) { }
                    }
                    items.put(item); taken++;
                }
            } while (cursor.moveToNext());
        }
        result.put("items", items);
        return result;
    }
    private void queryDeviceMedia(JSONObject request) {
        if (request == null) return;
        final String requestId = request.optString("id", "");
        final String category = request.optString("category", "all");
        final String eventName = request.optString("eventName", "moduli-media-result");
        final int offset = Math.max(0, request.optInt("offset", 0));
        final int pageSize = Math.max(1, Math.min(72, request.optInt("pageSize", 36)));
        new Thread(() -> {
            JSONObject response = new JSONObject();
            try {
                JSONObject access = new JSONObject(), counts = new JSONObject();
                ArrayList<JSONObject> merged = new ArrayList<>();
                String[] kinds = new String[]{"images", "videos", "audio"};
                String requestedTypes = request.optString("mediaTypes", "all");
                boolean hasMore = false; int total = 0;
                for (String kind : kinds) {
                    boolean requested = wantsMediaType(requestedTypes, kind);
                    access.put(kind, requested ? mediaPermissionState(kind) : "notRequested");
                    if (!requested) { counts.put(kind, 0); continue; }
                    JSONObject page = queryMediaKind(kind, offset, pageSize);
                    int count = page.optInt("total", 0); counts.put(kind, count);
                    boolean include = "all".equals(category) || kind.equals(category);
                    if (include) {
                        total += count;
                        if (count > offset + pageSize) hasMore = true;
                        org.json.JSONArray rows = page.optJSONArray("items");
                        if (rows != null) for (int i = 0; i < rows.length(); i++) { JSONObject item = rows.optJSONObject(i); if (item != null) { item.put("thumb", item.optString("thumbnail", "")); merged.add(item); } }
                    }
                }
                Collections.sort(merged, (a, b) -> Long.compare(b.optLong("dateAdded", 0L), a.optLong("dateAdded", 0L)));
                org.json.JSONArray outputItems = new org.json.JSONArray(); for (JSONObject item : merged) outputItems.put(item);
                response.put("id", requestId); response.put("ok", true); response.put("category", category); response.put("offset", offset); response.put("pageSize", pageSize);
                response.put("counts", counts); response.put("access", access); response.put("items", outputItems); response.put("total", total); response.put("hasMore", hasMore);
                response.put("accessNote", "Counts include only media this app is currently allowed to see. Selected-photo access may show a smaller library.");
            } catch (Exception error) {
                try { response.put("id", requestId); response.put("ok", false); response.put("error", error.getMessage() == null ? "Could not read the media library." : error.getMessage()); } catch (Exception ignored) { }
            }
            runOnUiThread(() -> dispatchNativeEvent(eventName, response));
        }, "ModuliMediaQuery").start();
    }
    private void handleNativeMessage(String payload) {
        try {
            JSONObject data = new JSONObject(payload);
            String type = data.optString("type");
            if ("mediaLibrary".equals(type)) {
                if (!allowMediaLibrary) return;
                beginMediaLibrary(data);
            } else if ("tool".equals(type) && "gallery".equals(data.optString("op"))) {
                if (!allowMediaLibrary) return;
                JSONObject query = new JSONObject(data.toString()); query.put("category", "all"); query.put("mediaTypes", "all"); query.put("eventName", "moduli-tool-result"); query.put("pageSize", Math.max(1, Math.min(72, query.optInt("pageSize", 36)))); beginMediaLibrary(query);
            } else if ("tool".equals(type) && "open".equals(data.optString("op"))) {
                String raw = data.optString("uri", ""); String mime = data.optString("mime", "*/*");
                if (raw.startsWith("content://") || raw.startsWith("https://")) { Intent view = new Intent(Intent.ACTION_VIEW); view.setDataAndType(Uri.parse(raw), mime); view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); try { startActivity(Intent.createChooser(view, "Open media")); } catch (ActivityNotFoundException ignored) { } }
            } else if ("pickContact".equals(type)) {
                if (!allowContactsPicker || contactChooser == null) return;
                Intent pick = new Intent(Intent.ACTION_PICK, ContactsContract.Contacts.CONTENT_URI);
                try { contactChooser.launch(pick); } catch (ActivityNotFoundException ignored) { JSONObject failure = new JSONObject(); failure.put("error", "No contacts app is available."); dispatchNativeEvent("moduli-contact-result", failure); }
            } else if ("contacts".equals(type)) {
                if (!isDeclaredPermissionInManifest("READ_CONTACTS") || checkSelfPermission("android.permission.READ_CONTACTS") != PackageManager.PERMISSION_GRANTED) {
                    JSONObject result = new JSONObject(); result.put("type", "contacts"); result.put("text", "Allow Contacts permission first."); dispatchNativeEvent("moduli-native", result);
                } else {
                    int count = 0;
                    try (Cursor cursor = getContentResolver().query(ContactsContract.Contacts.CONTENT_URI, new String[]{ContactsContract.Contacts._ID}, null, null, null)) { if (cursor != null) count = cursor.getCount(); }
                    JSONObject result = new JSONObject(); result.put("type", "contacts"); result.put("text", count + " contacts are accessible to this app."); dispatchNativeEvent("moduli-native", result);
                }
            } else if ("calendar".equals(type)) {
                if (!isDeclaredPermissionInManifest("READ_CALENDAR") || checkSelfPermission("android.permission.READ_CALENDAR") != PackageManager.PERMISSION_GRANTED) {
                    JSONObject result = new JSONObject(); result.put("type", "calendar"); result.put("text", "Allow Calendar permission first."); dispatchNativeEvent("moduli-native", result);
                } else {
                    int count = 0;
                    try (Cursor cursor = getContentResolver().query(android.provider.CalendarContract.Events.CONTENT_URI, new String[]{android.provider.CalendarContract.Events._ID}, null, null, null)) { if (cursor != null) count = cursor.getCount(); }
                    JSONObject result = new JSONObject(); result.put("type", "calendar"); result.put("text", count + " calendar events are accessible to this app."); dispatchNativeEvent("moduli-native", result);
                }
            } else if ("images".equals(type) || "video".equals(type) || "audio".equals(type)) {
                String kind = "images".equals(type) ? "images" : ("video".equals(type) ? "videos" : "audio");
                JSONObject page = queryMediaKind(kind, 0, 1);
                String access = page.optString("access", "denied");
                JSONObject result = new JSONObject(); result.put("type", type);
                result.put("text", ("denied".equals(access) ? "Media access is not granted." : page.optInt("total", 0) + " " + kind + " available."));
                dispatchNativeEvent("moduli-native", result);
            } else if ("bluetooth".equals(type)) {
                String message = "Bluetooth is unavailable on this device.";
                if (Build.VERSION.SDK_INT < 31 || checkSelfPermission("android.permission.BLUETOOTH_CONNECT") == PackageManager.PERMISSION_GRANTED) {
                    android.bluetooth.BluetoothManager manager = (android.bluetooth.BluetoothManager)getSystemService(BLUETOOTH_SERVICE);
                    android.bluetooth.BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
                    message = adapter == null ? "Bluetooth is unavailable." : (adapter.isEnabled() ? adapter.getBondedDevices().size() + " paired Bluetooth devices." : "Bluetooth is turned off.");
                } else message = "Allow Bluetooth permission first.";
                JSONObject result = new JSONObject(); result.put("type", "bluetooth"); result.put("text", message); dispatchNativeEvent("moduli-native", result);
            } else if ("call".equals(type)) {
                String number = data.optString("number", "").trim();
                if (!number.matches("[+]?[0-9*#]{3,20}")) {
                    JSONObject result = new JSONObject(); result.put("type", "call"); result.put("text", "Enter a valid phone number."); dispatchNativeEvent("moduli-native", result);
                } else if (!isDeclaredPermissionInManifest("CALL_PHONE") || checkSelfPermission("android.permission.CALL_PHONE") != PackageManager.PERMISSION_GRANTED) {
                    JSONObject result = new JSONObject(); result.put("type", "call"); result.put("text", "Allow Phone Calls permission first."); dispatchNativeEvent("moduli-native", result);
                } else {
                    Intent call = new Intent(Intent.ACTION_CALL, Uri.parse("tel:" + number));
                    try { startActivity(call); } catch (ActivityNotFoundException error) { JSONObject result = new JSONObject(); result.put("type", "call"); result.put("text", "No phone app is available."); dispatchNativeEvent("moduli-native", result); }
                }
            } else if ("network".equals(type)) {
                android.net.ConnectivityManager manager = (android.net.ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
                android.net.Network active = manager == null ? null : manager.getActiveNetwork();
                android.net.NetworkCapabilities caps = manager == null || active == null ? null : manager.getNetworkCapabilities(active);
                boolean connected = caps != null && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET);
                JSONObject result = new JSONObject(); result.put("type", "network"); result.put("text", connected ? "A network connection is available." : "No active network connection."); dispatchNativeEvent("moduli-native", result);
            } else if ("ask".equals(type)) {
                requestDeclaredPermissions(data.optString("list", ""));
            } else if ("status".equals(type) || "getPermissionStatus".equals(type)) {
                dispatchPermissionStatus(data.optString("list", ""));
            } else if ("settings".equals(type)) {
                Intent settings = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null));
                startActivity(settings);
            } else if ("scheduleReminder".equals(type)) {
                if (!allowNotifications) return;
                pendingReminderTitle = data.optString("title", "Reminder");
                pendingReminderAt = data.optLong("at", 0L);
                if (pendingReminderAt <= System.currentTimeMillis()) return;
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, MODULI_NOTIFICATION_REQUEST);
                else scheduleReminderNow(pendingReminderTitle, pendingReminderAt);
            } else if ("biometricAuth".equals(type)) {
                security.biometricAuth(data);
            } else if ("secureSet".equals(type) || "secureGet".equals(type) || "secureDelete".equals(type)) {
                security.secure(type, data);
            } else if ("share".equals(type)) {
                if (!allowShare) return;
                String title = data.optString("title", "Share");
                String text = data.optString("text", "");
                String url = data.optString("url", "");
                String payloadText = text + (url.isEmpty() ? "" : "\n" + url);
                Intent send = new Intent(Intent.ACTION_SEND); send.setType("text/plain"); send.putExtra(Intent.EXTRA_TEXT, payloadText);
                try { startActivity(Intent.createChooser(send, title)); } catch (ActivityNotFoundException ignored) { }
            } else if ("requestPreciseLocation".equals(type)) {
                if (!webLocation || !webPreciseLocation) return;
                if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                    webView.evaluateJavascript("window.dispatchEvent(new CustomEvent('moduli-precise-location-result',{detail:{granted:true}}))", null);
                } else {
                    requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION}, MODULI_FINE_LOCATION_REQUEST);
                }
            } else if ("copy".equals(type)) {
                if (!allowClipboard) return;
                ClipboardManager clipboard = (ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
                if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("Copied text", data.optString("text", "")));
            } else if ("vibrate".equals(type)) {
                if (!allowHaptics) return;
                Vibrator vibrator = (Vibrator)getSystemService(VIBRATOR_SERVICE);
                if (vibrator != null && vibrator.hasVibrator()) {
                    long duration = Math.max(1L, Math.min(5000L, data.optLong("milliseconds", 35L)));
                    if (Build.VERSION.SDK_INT >= 26) vibrator.vibrate(VibrationEffect.createOneShot(duration, VibrationEffect.DEFAULT_AMPLITUDE));
                    else vibrator.vibrate(duration);
                }
            }
        } catch (Exception ignored) { }
    }
    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == MODULI_PERMISSION_REQUEST && pendingWebPermission != null) {
            boolean ok = true; for (int result : grantResults) if (result != PackageManager.PERMISSION_GRANTED) ok = false;
            if (ok) { java.util.ArrayList<String> granted = new java.util.ArrayList<>(); for (String resource : pendingWebPermission.getResources()) { if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource) && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) granted.add(resource); if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource) && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) granted.add(resource); } if (!granted.isEmpty()) pendingWebPermission.grant(granted.toArray(new String[0])); else pendingWebPermission.deny(); } else pendingWebPermission.deny();
            pendingWebPermission = null;
        } else if (requestCode == MODULI_MANUAL_PERMISSION_REQUEST) {
            manualPermissionRequestPending = false;
            dispatchPermissionStatus("");
            dispatchNativeEvent("moduli-permissions-changed", new JSONObject());
        } else if (requestCode == MODULI_MEDIA_PERMISSION_REQUEST) {
            JSONObject pending = pendingMediaRequest; pendingMediaRequest = null;
            if (pending != null) queryDeviceMedia(pending);
        } else if (requestCode == MODULI_NOTIFICATION_REQUEST) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) scheduleReminderNow(pendingReminderTitle, pendingReminderAt);
            pendingReminderTitle = null; pendingReminderAt = 0;
        } else if (requestCode == MODULI_PERMISSION_REQUEST + 1 && pendingGeoCallback != null) {
            boolean coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            boolean fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            boolean ok = pendingGeoPrecise ? fine : (coarse || fine);
            pendingGeoCallback.invoke(pendingGeoOrigin, ok, false); pendingGeoCallback = null; pendingGeoOrigin = null; pendingGeoPrecise = false;
        } else if (requestCode == MODULI_FINE_LOCATION_REQUEST) {
            boolean fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            webView.evaluateJavascript("window.dispatchEvent(new CustomEvent('moduli-precise-location-result',{detail:{granted:"+fine+"}}))", null);
        }
    }
    @Override protected void onResume() {
        super.onResume();
        if (webView != null) webView.post(() -> {
            dispatchPermissionStatus("");
            dispatchNativeEvent("moduli-permissions-changed", new JSONObject());
        });
    }
    @Override public void onBackPressed() {
        webView.evaluateJavascript("Boolean(window.__MODULI_APP__ && window.__MODULI_APP__.canBack && window.__MODULI_APP__.canBack())", result -> {
            if ("true".equals(result)) webView.evaluateJavascript("window.__MODULI_APP__.back()", null);
            else if (webView.canGoBack()) webView.goBack();
            else MainActivity.super.onBackPressed();
        });
    }
    @Override protected void onDestroy() {
        if (pendingFiles != null) { pendingFiles.onReceiveValue(null); pendingFiles = null; }
        webView.destroy();
        super.onDestroy();
    }
}
