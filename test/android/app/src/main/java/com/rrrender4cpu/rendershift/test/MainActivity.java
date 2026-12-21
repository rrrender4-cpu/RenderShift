package com.rrrender4cpu.rendershift.test;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Build;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.IOException;
import java.security.GeneralSecurityException;
import org.json.JSONException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

public final class MainActivity extends Activity {
    private static final String START_URL =
            "https://rrrender4-cpu.github.io/RenderShift/test/";
    private static final String OWNER_WHATSAPP_NUMBER = "201061105205";
    private WebView webView;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        NotificationHelper.createChannel(this);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(
                    this,
                    new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    501);
        }

        try {
            if (!ActivationStore.isActivated(this)) {
                showActivationScreen();
                return;
            }
        } catch (GeneralSecurityException | IOException error) {
            Toast.makeText(this,
                    "تعذر تحميل حالة تفعيل الجهاز.",
                    Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        showApp();
    }

    private void showActivationScreen() {
        final String deviceId = ActivationStore.getDeviceId(this);

        ScrollView scrollView = new ScrollView(this);
        scrollView.setFillViewport(true);
        scrollView.setBackgroundColor(0xFFF5F7FA);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER_HORIZONTAL);
        layout.setPadding(dp(28), dp(48), dp(28), dp(28));

        TextView title = new TextView(this);
        title.setText("تفعيل RenderShift");
        title.setTextSize(24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        title.setTextColor(0xFF172033);

        TextView message = new TextView(this);
        message.setText("تواصل مع المطور للحصول على كلمة تفعيل هذا الجهاز.\nبعد التفعيل لن تحتاج إلى إدخال كلمة السر مرة أخرى.");
        message.setTextSize(16);
        message.setGravity(Gravity.CENTER);
        message.setTextColor(0xFF4B5565);
        message.setPadding(0, dp(16), 0, dp(20));

        Button whatsappButton = new Button(this);
        whatsappButton.setText("تواصل مع المطور عبر واتساب");
        whatsappButton.setAllCaps(false);
        whatsappButton.setTextColor(0xFFFFFFFF);
        whatsappButton.setTextSize(16);
        whatsappButton.setBackgroundColor(0xFF25D366);
        whatsappButton.setOnClickListener(view -> openWhatsAppRequest(deviceId));

        TextView passwordHint = new TextView(this);
        passwordHint.setText("بعد أن يرسل لك المطور كلمة التفعيل، أدخلها هنا:");
        passwordHint.setTextSize(15);
        passwordHint.setGravity(Gravity.CENTER);
        passwordHint.setTextColor(0xFF4B5565);
        passwordHint.setPadding(0, dp(24), 0, dp(8));

        EditText passwordField = new EditText(this);
        passwordField.setHint("كلمة التفعيل");
        passwordField.setSingleLine(true);
        passwordField.setGravity(Gravity.CENTER);
        passwordField.setTextSize(18);

        Button activateButton = new Button(this);
        activateButton.setText("تفعيل الجهاز");
        activateButton.setAllCaps(false);
        activateButton.setTextColor(0xFFFFFFFF);
        activateButton.setTextSize(16);
        activateButton.setBackgroundColor(0xFF2563EB);
        activateButton.setOnClickListener(view -> {
            String enteredPassword = passwordField.getText().toString();
            if (enteredPassword.trim().isEmpty()) {
                passwordField.setError("أدخل كلمة التفعيل");
                return;
            }
            activateButton.setEnabled(false);
            ExecutorService executor = Executors.newSingleThreadExecutor();
            executor.execute(() -> {
                boolean activated = false;
                Exception failure = null;
                try {
                    activated = ActivationStore.validateAndActivate(this, enteredPassword);
                } catch (GeneralSecurityException | IOException | JSONException error) {
                    failure = error;
                }
                final boolean activationSucceeded = activated;
                final Exception activationFailure = failure;
                runOnUiThread(() -> {
                    activateButton.setEnabled(true);
                    executor.shutdown();
                    if (activationSucceeded) {
                        showApp();
                    } else if (activationFailure == null) {
                        passwordField.setText("");
                        passwordField.requestFocus();
                        Toast.makeText(this,
                                "كلمة التفعيل غير صحيحة أو منتهية أو مستخدمة من قبل.",
                                Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(this,
                                "تعذر التحقق من التفعيل. راجع الاتصال بالإنترنت.",
                                Toast.LENGTH_LONG).show();
                    }
                });
            });
        });

        layout.addView(title);
        layout.addView(message);
        layout.addView(whatsappButton);
        layout.addView(passwordHint);
        layout.addView(passwordField);
        layout.addView(activateButton);
        scrollView.addView(layout);
        setContentView(scrollView);
    }

    private void openWhatsAppRequest(String deviceId) {
        String text = "طلب تفعيل RenderShift\n"
                + "معرّف الجهاز: " + deviceId;
        Uri uri = Uri.parse("https://wa.me/" + OWNER_WHATSAPP_NUMBER
                + "?text=" + Uri.encode(text));
        Intent intent = new Intent(Intent.ACTION_VIEW, uri);
        try {
            startActivity(intent);
        } catch (Exception error) {
            Toast.makeText(this,
                    "لا يوجد تطبيق واتساب على هذا الجهاز.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void showApp() {
        DailySyncScheduler.ensureScheduled(this);
        webView = new WebView(this);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        webView.addJavascriptInterface(new SnapshotBridge(this), "RenderShiftNative");
        webView.addJavascriptInterface(new NotificationBridge(this), "RenderShiftNotifications");
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                return !"https".equalsIgnoreCase(uri.getScheme())
                        || !"rrrender4-cpu.github.io".equalsIgnoreCase(uri.getHost());
            }
        });
        setContentView(webView);
        webView.loadUrl(START_URL);
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
