package com.couchdeck.remote;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.widget.ScrollView;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity implements RemoteController.Callback {
    private static final int REQ_RECORD_AUDIO = 101;
    private static final int REQ_VOICE_POPUP = 102;
    private static final int REQ_BT_PERMS = 103;

    private RemoteController controller;
    private final Handler handler = new Handler(Looper.getMainLooper());

    // Header
    private View statusDot;
    private TextView statusText, latencyText, diagText;

    // Pages & Bottom Nav
    private View pageRemote, pageKeyboard, pageApps, pageTools;
    private ImageView navRemoteIcon, navKeyboardIcon, navAppsIcon, navToolsIcon;
    private TextView navRemoteLabel, navKeyboardLabel, navAppsLabel, navToolsLabel;

    // Remote Page
    private TextView modeDpad, modeSwipe, modeMouse;
    private View dpadContainer, touchpadContainer, mouseExtraRow;
    private TouchpadView touchpadView;

    // Keyboard & Voice Page
    private LinearLayout btnHeroMic;
    private TextView heroMicLabel, voiceTranscriptText, quickBarVoiceText;
    private TextView chipVoiceModeType, chipVoiceModeCmd, chipVoiceAutoEnter, chipLiveSync;
    private EditText remoteEditText;
    private boolean voiceCommandMode = false;
    private boolean voiceAutoEnter = true;
    private boolean liveSyncEnabled = true;

    private boolean suppressTextWatcher = false;
    private String lastSyncedText = "";
    private final Runnable composingFlushRunnable = this::flushEditTextToTv;

    // Speech
    private SpeechRecognizer speechRecognizer;
    private boolean isListening = false;

    // Apps & Numpad
    private TextView subTabApps, subTabNumpad;
    private View appsSubPanel, numpadSubPanel;
    private EditText appsFilterInput;
    private LinearLayout appsListContainer, numpadContainer;
    private List<RemoteTransport.AppEntry> cachedApps = new ArrayList<>();

    // Tools & Screen
    private ImageView tvScreenImage;
    private TextView screenStatusLabel, sleepTimerStatus;
    private Button btnAutoScreen;
    private boolean autoScreenEnabled = false;
    private final Runnable autoScreenRunnable = new Runnable() {
        @Override
        public void run() {
            if (!autoScreenEnabled) return;
            captureTvScreen(true);
            handler.postDelayed(this, 2200);
        }
    };

    // Sleep timer
    private long sleepTargetMs = 0L;
    private final Runnable sleepTickRunnable = new Runnable() {
        @Override
        public void run() {
            if (sleepTargetMs <= 0L) return;
            long remSec = (sleepTargetMs - System.currentTimeMillis()) / 1000L;
            if (remSec <= 0L) {
                sleepTargetMs = 0L;
                sleepTimerStatus.setText("Off");
                controller.sendKey(KeyEvent.KEYCODE_SLEEP);
                showToast("Sleep timer triggered");
                return;
            }
            sleepTimerStatus.setText(String.format(Locale.US, "%dm %02ds", remSec / 60, remSec % 60));
            handler.postDelayed(this, 1000);
        }
    };

    // Connection dialog dynamic list
    private LinearLayout discoveredContainer;
    private AlertDialog activeConnectDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        controller = RemoteController.getInstance(this);
        bindViews();
        controller.setCallback(this);
        setupRemoteButtons();
        setupVoiceAndKeyboard();
        setupAppsAndNumpad();
        setupToolsAndScreen();
        setupBottomNavAndQuickBar();

        updateDiagnostics();
        controller.startDiscovery();
        controller.connectAsync();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        autoScreenEnabled = false;
        handler.removeCallbacksAndMessages(null);
        if (speechRecognizer != null) {
            speechRecognizer.destroy();
            speechRecognizer = null;
        }
        controller.stopDiscovery();
        controller.disconnect();
    }

    private void bindViews() {
        statusDot = findViewById(R.id.statusDot);
        statusText = findViewById(R.id.statusText);
        latencyText = findViewById(R.id.latencyText);
        diagText = findViewById(R.id.diagText);

        pageRemote = findViewById(R.id.pageRemote);
        pageKeyboard = findViewById(R.id.pageKeyboard);
        pageApps = findViewById(R.id.pageApps);
        pageTools = findViewById(R.id.pageTools);

        navRemoteIcon = findViewById(R.id.navRemoteIcon);
        navKeyboardIcon = findViewById(R.id.navKeyboardIcon);
        navAppsIcon = findViewById(R.id.navAppsIcon);
        navToolsIcon = findViewById(R.id.navToolsIcon);
        navRemoteLabel = findViewById(R.id.navRemoteLabel);
        navKeyboardLabel = findViewById(R.id.navKeyboardLabel);
        navAppsLabel = findViewById(R.id.navAppsLabel);
        navToolsLabel = findViewById(R.id.navToolsLabel);

        modeDpad = findViewById(R.id.modeDpad);
        modeSwipe = findViewById(R.id.modeSwipe);
        modeMouse = findViewById(R.id.modeMouse);
        dpadContainer = findViewById(R.id.dpadContainer);
        touchpadContainer = findViewById(R.id.touchpadContainer);
        mouseExtraRow = findViewById(R.id.mouseExtraRow);
        touchpadView = findViewById(R.id.touchpadView);

        btnHeroMic = findViewById(R.id.btnHeroMic);
        heroMicLabel = findViewById(R.id.heroMicLabel);
        voiceTranscriptText = findViewById(R.id.voiceTranscriptText);
        quickBarVoiceText = findViewById(R.id.quickBarVoiceText);
        chipVoiceModeType = findViewById(R.id.chipVoiceModeType);
        chipVoiceModeCmd = findViewById(R.id.chipVoiceModeCmd);
        chipVoiceAutoEnter = findViewById(R.id.chipVoiceAutoEnter);
        chipLiveSync = findViewById(R.id.chipLiveSync);
        remoteEditText = findViewById(R.id.remoteEditText);

        subTabApps = findViewById(R.id.subTabApps);
        subTabNumpad = findViewById(R.id.subTabNumpad);
        appsSubPanel = findViewById(R.id.appsSubPanel);
        numpadSubPanel = findViewById(R.id.numpadSubPanel);
        appsFilterInput = findViewById(R.id.appsFilterInput);
        appsListContainer = findViewById(R.id.appsListContainer);
        numpadContainer = findViewById(R.id.numpadContainer);

        tvScreenImage = findViewById(R.id.tvScreenImage);
        screenStatusLabel = findViewById(R.id.screenStatusLabel);
        sleepTimerStatus = findViewById(R.id.sleepTimerStatus);
        btnAutoScreen = findViewById(R.id.btnAutoScreen);
    }

    private void setupRemoteButtons() {
        findViewById(R.id.statusPill).setOnClickListener(v -> showConnectionDialog());
        findViewById(R.id.btnTopHud).setOnClickListener(v -> {
            haptic(v);
            controller.openHud();
        });
        findViewById(R.id.btnTopSettings).setOnClickListener(v -> {
            haptic(v);
            controller.openSettings("android.settings.SETTINGS");
        });
        findViewById(R.id.btnTopPower).setOnClickListener(v -> {
            haptic(v);
            showPowerMenu();
        });

        modeDpad.setOnClickListener(v -> setPadMode(0));
        modeSwipe.setOnClickListener(v -> setPadMode(1));
        modeMouse.setOnClickListener(v -> setPadMode(2));

        bindHoldRepeat(findViewById(R.id.btnUp), KeyEvent.KEYCODE_DPAD_UP);
        bindHoldRepeat(findViewById(R.id.btnDown), KeyEvent.KEYCODE_DPAD_DOWN);
        bindHoldRepeat(findViewById(R.id.btnLeft), KeyEvent.KEYCODE_DPAD_LEFT);
        bindHoldRepeat(findViewById(R.id.btnRight), KeyEvent.KEYCODE_DPAD_RIGHT);

        View btnOk = findViewById(R.id.btnOk);
        btnOk.setOnClickListener(v -> {
            haptic(v);
            controller.sendKey(KeyEvent.KEYCODE_DPAD_CENTER);
        });
        btnOk.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            controller.sendKeyLong(KeyEvent.KEYCODE_DPAD_CENTER);
            return true;
        });

        touchpadView.setListener(new TouchpadView.Listener() {
            @Override
            public void onDpadDirection(int keyCode) {
                controller.sendKey(keyCode);
            }

            @Override
            public void onTapAction(boolean isMouse) {
                if (isMouse) controller.sendMouseClick();
                else controller.sendKey(KeyEvent.KEYCODE_DPAD_CENTER);
            }

            @Override
            public void onTwoFingerBack() {
                controller.sendKey(KeyEvent.KEYCODE_BACK);
            }

            @Override
            public void onLongPressMenu() {
                controller.sendKey(KeyEvent.KEYCODE_MENU);
            }

            @Override
            public void onMouseMove(float dx, float dy) {
                controller.sendMouseMove(dx, dy);
            }

            @Override
            public void onMouseScroll(float vscroll) {
                controller.sendMouseScroll(vscroll);
            }
        });

        findViewById(R.id.btnMouseClick).setOnClickListener(v -> {
            haptic(v);
            controller.sendMouseClick();
        });
        findViewById(R.id.btnMouseScrollUp).setOnClickListener(v -> {
            haptic(v);
            controller.sendMouseScroll(2f);
        });
        findViewById(R.id.btnMouseScrollDown).setOnClickListener(v -> {
            haptic(v);
            controller.sendMouseScroll(-2f);
        });

        View btnBack = findViewById(R.id.btnBack);
        btnBack.setOnClickListener(v -> {
            haptic(v);
            controller.sendKey(KeyEvent.KEYCODE_BACK);
        });
        btnBack.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            controller.sendKey(KeyEvent.KEYCODE_ESCAPE);
            return true;
        });

        View btnHome = findViewById(R.id.btnHome);
        btnHome.setOnClickListener(v -> {
            haptic(v);
            controller.sendKey(KeyEvent.KEYCODE_HOME);
        });
        btnHome.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            controller.openHud();
            return true;
        });

        View btnMenu = findViewById(R.id.btnMenu);
        btnMenu.setOnClickListener(v -> {
            haptic(v);
            controller.sendKey(KeyEvent.KEYCODE_MENU);
        });
        btnMenu.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            controller.sendKey(KeyEvent.KEYCODE_APP_SWITCH);
            return true;
        });

        findViewById(R.id.btnPrev).setOnClickListener(v -> { haptic(v); controller.sendKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS); });
        bindHoldRepeat(findViewById(R.id.btnRew), KeyEvent.KEYCODE_MEDIA_REWIND);
        findViewById(R.id.btnPlayPause).setOnClickListener(v -> { haptic(v); controller.sendKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); });
        bindHoldRepeat(findViewById(R.id.btnFf), KeyEvent.KEYCODE_MEDIA_FAST_FORWARD);
        findViewById(R.id.btnNext).setOnClickListener(v -> { haptic(v); controller.sendKey(KeyEvent.KEYCODE_MEDIA_NEXT); });

        bindHoldRepeat(findViewById(R.id.btnVolDown), KeyEvent.KEYCODE_VOLUME_DOWN);
        findViewById(R.id.btnMute).setOnClickListener(v -> { haptic(v); controller.sendKey(KeyEvent.KEYCODE_VOLUME_MUTE); });
        bindHoldRepeat(findViewById(R.id.btnVolUp), KeyEvent.KEYCODE_VOLUME_UP);
        findViewById(R.id.btnCaptions).setOnClickListener(v -> { haptic(v); controller.sendKey(KeyEvent.KEYCODE_CAPTIONS); });
        findViewById(R.id.btnStop).setOnClickListener(v -> { haptic(v); controller.sendKey(KeyEvent.KEYCODE_MEDIA_STOP); });
    }

    private void setPadMode(int idx) {
        modeDpad.setBackgroundResource(idx == 0 ? R.drawable.bg_pill_active : 0);
        modeSwipe.setBackgroundResource(idx == 1 ? R.drawable.bg_pill_active : 0);
        modeMouse.setBackgroundResource(idx == 2 ? R.drawable.bg_pill_active : 0);
        modeDpad.setTextColor(getColor(idx == 0 ? R.color.text_primary : R.color.text_secondary));
        modeSwipe.setTextColor(getColor(idx == 1 ? R.color.text_primary : R.color.text_secondary));
        modeMouse.setTextColor(getColor(idx == 2 ? R.color.text_primary : R.color.text_secondary));

        dpadContainer.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        touchpadContainer.setVisibility(idx != 0 ? View.VISIBLE : View.GONE);
        mouseExtraRow.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
        if (idx == 1) touchpadView.setMode(TouchpadView.Mode.SWIPE_DPAD);
        if (idx == 2) touchpadView.setMode(TouchpadView.Mode.MOUSE_CURSOR);
    }

    private void bindHoldRepeat(View view, int keyCode) {
        final Runnable[] repeater = new Runnable[1];
        repeater[0] = () -> {
            controller.sendKey(keyCode);
            handler.postDelayed(repeater[0], 115);
        };
        view.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.setPressed(true);
                    haptic(v);
                    controller.sendKey(keyCode);
                    handler.removeCallbacks(repeater[0]);
                    handler.postDelayed(repeater[0], 340);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.setPressed(false);
                    handler.removeCallbacks(repeater[0]);
                    return true;
            }
            return false;
        });
    }

    private void setupVoiceAndKeyboard() {
        btnHeroMic.setOnClickListener(v -> {
            haptic(v);
            toggleInAppVoice();
        });

        chipVoiceModeType.setOnClickListener(v -> {
            voiceCommandMode = false;
            updateVoiceModeChips();
        });
        chipVoiceModeCmd.setOnClickListener(v -> {
            voiceCommandMode = true;
            updateVoiceModeChips();
        });
        chipVoiceAutoEnter.setOnClickListener(v -> {
            voiceAutoEnter = !voiceAutoEnter;
            updateVoiceModeChips();
        });
        chipLiveSync.setOnClickListener(v -> {
            liveSyncEnabled = !liveSyncEnabled;
            chipLiveSync.setText(liveSyncEnabled ? "Live Sync: ON" : "Live Sync: OFF");
            chipLiveSync.setBackgroundResource(liveSyncEnabled ? R.drawable.bg_pill_active : R.drawable.bg_pill);
            lastSyncedText = liveSyncEnabled ? remoteEditText.getText().toString() : "";
        });

        findViewById(R.id.btnSystemVoicePopup).setOnClickListener(v -> launchVoicePopupIntent());

        remoteEditText.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                if (suppressTextWatcher || !liveSyncEnabled) return;
                handler.removeCallbacks(composingFlushRunnable);
                int compStart = BaseInputConnection.getComposingSpanStart(s);
                int compEnd = BaseInputConnection.getComposingSpanEnd(s);
                if (compStart >= 0 && compEnd > compStart) {
                    // Sync committed prefix immediately if new committed chars exist,
                    // and debounce the composing word (supports Gboard voice typing!).
                    if (compStart > lastSyncedText.length()) {
                        applyTextDiffToTv(s.subSequence(0, compStart).toString());
                    }
                    handler.postDelayed(composingFlushRunnable, 320);
                } else {
                    handler.postDelayed(composingFlushRunnable, 40);
                }
            }
        });

        remoteEditText.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE
                    || actionId == EditorInfo.IME_ACTION_SEARCH
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                sendCurrentInput(true);
                return true;
            }
            return false;
        });

        findViewById(R.id.btnClearLocalBox).setOnClickListener(v -> {
            suppressTextWatcher = true;
            remoteEditText.setText("");
            lastSyncedText = "";
            suppressTextWatcher = false;
        });

        findViewById(R.id.btnSendText).setOnClickListener(v -> {
            haptic(v);
            sendCurrentInput(false);
        });
        findViewById(R.id.btnSendEnter).setOnClickListener(v -> {
            haptic(v);
            sendCurrentInput(true);
        });
        findViewById(R.id.btnPasteSend).setOnClickListener(v -> {
            haptic(v);
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
                if (cs != null && cs.length() > 0) {
                    String clip = cs.toString();
                    suppressTextWatcher = true;
                    remoteEditText.setText(clip);
                    remoteEditText.setSelection(clip.length());
                    lastSyncedText = clip;
                    suppressTextWatcher = false;
                    controller.sendText(clip, false);
                    showToast("Pasted to TV");
                }
            } else {
                showToast("Clipboard is empty");
            }
        });

        bindHoldRepeat(findViewById(R.id.btnKeyBksp), KeyEvent.KEYCODE_DEL);
        findViewById(R.id.btnKeySpace).setOnClickListener(v -> { haptic(v); controller.sendKey(KeyEvent.KEYCODE_SPACE); });
        findViewById(R.id.btnKeyEnter).setOnClickListener(v -> { haptic(v); controller.sendKey(KeyEvent.KEYCODE_ENTER); });
        findViewById(R.id.btnClearTvField).setOnClickListener(v -> {
            haptic(v);
            controller.sendDels(45);
            suppressTextWatcher = true;
            remoteEditText.setText("");
            lastSyncedText = "";
            suppressTextWatcher = false;
        });

        LinearLayout symRow = findViewById(R.id.symbolChipsRow);
        String[] syms = {"https://", ".com", "/", ".", "@", "-", "_", "?", "="};
        for (String sym : syms) {
            Button b = new Button(this);
            b.setText(sym);
            b.setAllCaps(false);
            b.setTextSize(12f);
            b.setTextColor(getColor(R.color.text_primary));
            b.setBackgroundResource(R.drawable.bg_pill);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
            lp.setMargins(0, 0, dp(6), 0);
            b.setLayoutParams(lp);
            b.setPadding(dp(12), 0, dp(12), 0);
            b.setOnClickListener(v -> {
                haptic(v);
                controller.sendText(sym, false);
            });
            symRow.addView(b);
        }
    }

    private void updateVoiceModeChips() {
        chipVoiceModeType.setBackgroundResource(!voiceCommandMode ? R.drawable.bg_pill_active : R.drawable.bg_pill);
        chipVoiceModeType.setTextColor(getColor(!voiceCommandMode ? R.color.text_primary : R.color.text_secondary));
        chipVoiceModeCmd.setBackgroundResource(voiceCommandMode ? R.drawable.bg_pill_active : R.drawable.bg_pill);
        chipVoiceModeCmd.setTextColor(getColor(voiceCommandMode ? R.color.text_primary : R.color.text_secondary));
        chipVoiceAutoEnter.setText(voiceAutoEnter ? "Auto-Enter: ON" : "Auto-Enter: OFF");
        chipVoiceAutoEnter.setBackgroundResource(voiceAutoEnter ? R.drawable.bg_pill_active : R.drawable.bg_pill);
    }

    private void flushEditTextToTv() {
        if (!liveSyncEnabled) return;
        applyTextDiffToTv(remoteEditText.getText().toString());
    }

    private void applyTextDiffToTv(String target) {
        if (target.equals(lastSyncedText)) return;
        int minLen = Math.min(lastSyncedText.length(), target.length());
        int common = 0;
        while (common < minLen && lastSyncedText.charAt(common) == target.charAt(common)) {
            common++;
        }
        int dels = lastSyncedText.length() - common;
        String add = target.substring(common);
        controller.sendTextDiff(dels, add);
        lastSyncedText = target;
    }

    private void sendCurrentInput(boolean pressEnter) {
        handler.removeCallbacks(composingFlushRunnable);
        String current = remoteEditText.getText().toString();
        if (liveSyncEnabled) {
            applyTextDiffToTv(current);
            if (pressEnter) controller.sendKey(KeyEvent.KEYCODE_ENTER);
        } else {
            controller.sendText(current, pressEnter);
        }
        if (pressEnter) {
            suppressTextWatcher = true;
            remoteEditText.setText("");
            lastSyncedText = "";
            suppressTextWatcher = false;
        }
    }

    private void toggleInAppVoice() {
        if (isListening) {
            if (speechRecognizer != null) speechRecognizer.stopListening();
            setListeningUi(false);
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            launchVoicePopupIntent();
            return;
        }
        startSpeechRecognizer();
    }

    private void startSpeechRecognizer() {
        try {
            if (speechRecognizer != null) speechRecognizer.destroy();
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
            speechRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) {
                    setListeningUi(true);
                    voiceTranscriptText.setText("Listening... speak now");
                }
                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float rmsdB) {}
                @Override public void onBufferReceived(byte[] buffer) {}
                @Override public void onEndOfSpeech() { setListeningUi(false); }

                @Override
                public void onError(int error) {
                    setListeningUi(false);
                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS || error == SpeechRecognizer.ERROR_CLIENT) {
                        launchVoicePopupIntent();
                    } else if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        voiceTranscriptText.setText("Voice error (" + error + "). Try again or use Google Voice Dialog.");
                    }
                }

                @Override
                public void onPartialResults(Bundle partialResults) {
                    ArrayList<String> list = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list != null && !list.isEmpty()) {
                        voiceTranscriptText.setText("Heard: \"" + list.get(0) + "\"");
                    }
                }

                @Override
                public void onResults(Bundle results) {
                    setListeningUi(false);
                    ArrayList<String> list = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list != null && !list.isEmpty()) {
                        handleRecognizedSpeech(list.get(0));
                    }
                }

                @Override public void onEvent(int eventType, Bundle params) {}
            });
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            speechRecognizer.startListening(intent);
        } catch (Exception e) {
            setListeningUi(false);
            launchVoicePopupIntent();
        }
    }

    private void launchVoicePopupIntent() {
        try {
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to Fire TV");
            startActivityForResult(intent, REQ_VOICE_POPUP);
        } catch (Exception e) {
            showToast("No speech recognizer installed on phone");
        }
    }

    private void handleRecognizedSpeech(String text) {
        String status = controller.handleVoicePhrase(text, voiceCommandMode, voiceAutoEnter, cachedApps);
        voiceTranscriptText.setText(status);
        if (!voiceCommandMode && !voiceAutoEnter) {
            suppressTextWatcher = true;
            remoteEditText.setText(text);
            remoteEditText.setSelection(text.length());
            lastSyncedText = text;
            suppressTextWatcher = false;
        }
        showToast(status);
    }

    private void setListeningUi(boolean listening) {
        isListening = listening;
        heroMicLabel.setText(listening ? "Listening... Tap to Stop" : "Tap to Voice Type to TV");
        quickBarVoiceText.setText(listening ? "Listen..." : "Voice");
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_RECORD_AUDIO && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            toggleInAppVoice();
        } else if (requestCode == REQ_RECORD_AUDIO) {
            showToast("Microphone permission needed for direct Voice Type (or use your keyboard's mic!)");
        } else if (requestCode == REQ_BT_PERMS) {
            boolean allOk = grantResults.length > 0;
            for (int r : grantResults) {
                if (r != PackageManager.PERMISSION_GRANTED) allOk = false;
            }
            if (allOk) {
                if (RemoteController.MODE_BT.equals(controller.getMode())) {
                    controller.connectAsync();
                } else {
                    showConnectionDialog();
                }
            } else {
                showToast("Nearby Devices permission is needed for Bluetooth HID Remote");
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VOICE_POPUP && resultCode == RESULT_OK && data != null) {
            ArrayList<String> list = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (list != null && !list.isEmpty()) {
                handleRecognizedSpeech(list.get(0));
            }
        }
    }

    private void setupAppsAndNumpad() {
        subTabApps.setOnClickListener(v -> {
            subTabApps.setBackgroundResource(R.drawable.bg_pill_active);
            subTabNumpad.setBackgroundResource(0);
            subTabApps.setTextColor(getColor(R.color.text_primary));
            subTabNumpad.setTextColor(getColor(R.color.text_secondary));
            appsSubPanel.setVisibility(View.VISIBLE);
            numpadSubPanel.setVisibility(View.GONE);
        });
        subTabNumpad.setOnClickListener(v -> {
            subTabNumpad.setBackgroundResource(R.drawable.bg_pill_active);
            subTabApps.setBackgroundResource(0);
            subTabNumpad.setTextColor(getColor(R.color.text_primary));
            subTabApps.setTextColor(getColor(R.color.text_secondary));
            appsSubPanel.setVisibility(View.GONE);
            numpadSubPanel.setVisibility(View.VISIBLE);
        });

        findViewById(R.id.btnRefreshApps).setOnClickListener(v -> refreshAppsList());
        appsFilterInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { renderAppsGrid(s.toString()); }
        });

        buildNumpadAndExtraKeys();
    }

    private void buildNumpadAndExtraKeys() {
        numpadContainer.removeAllViews();
        Object[][] rows = {
                {"1", KeyEvent.KEYCODE_1, "2", KeyEvent.KEYCODE_2, "3", KeyEvent.KEYCODE_3},
                {"4", KeyEvent.KEYCODE_4, "5", KeyEvent.KEYCODE_5, "6", KeyEvent.KEYCODE_6},
                {"7", KeyEvent.KEYCODE_7, "8", KeyEvent.KEYCODE_8, "9", KeyEvent.KEYCODE_9},
                {"⌫ Del", KeyEvent.KEYCODE_DEL, "0", KeyEvent.KEYCODE_0, "⏎ Enter", KeyEvent.KEYCODE_ENTER},
                {"CH +", KeyEvent.KEYCODE_CHANNEL_UP, "Guide", KeyEvent.KEYCODE_GUIDE, "CH −", KeyEvent.KEYCODE_CHANNEL_DOWN},
                {"Page ▲", KeyEvent.KEYCODE_PAGE_UP, "Info", KeyEvent.KEYCODE_INFO, "Page ▼", KeyEvent.KEYCODE_PAGE_DOWN},
                {"TV Input", KeyEvent.KEYCODE_TV_INPUT, "Recents", KeyEvent.KEYCODE_APP_SWITCH, "Esc", KeyEvent.KEYCODE_ESCAPE},
                {"Red", KeyEvent.KEYCODE_PROG_RED, "Green", KeyEvent.KEYCODE_PROG_GREEN, "Yellow", KeyEvent.KEYCODE_PROG_YELLOW, "Blue", KeyEvent.KEYCODE_PROG_BLUE}
        };
        for (Object[] r : rows) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
            rlp.setMargins(0, 0, 0, dp(8));
            row.setLayoutParams(rlp);
            for (int i = 0; i < r.length; i += 2) {
                String label = (String) r[i];
                int code = (Integer) r[i + 1];
                Button b = new Button(this);
                b.setText(label);
                b.setAllCaps(false);
                b.setTextSize(14f);
                b.setTextColor(getColor(R.color.text_primary));
                b.setBackgroundResource(R.drawable.bg_btn_dark);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                if (i > 0) blp.setMargins(dp(8), 0, 0, 0);
                b.setLayoutParams(blp);
                b.setOnClickListener(v -> {
                    haptic(v);
                    controller.sendKey(code);
                });
                row.addView(b);
            }
            numpadContainer.addView(row);
        }
    }

    private void refreshAppsList() {
        controller.loadApps(new RemoteController.DataCallback<List<RemoteTransport.AppEntry>>() {
            @Override
            public void onSuccess(List<RemoteTransport.AppEntry> result) {
                cachedApps = result;
                renderAppsGrid(appsFilterInput.getText().toString());
            }

            @Override
            public void onError(String error) {
                showToast("Could not load apps: " + error);
            }
        });
    }

    private void renderAppsGrid(String filter) {
        appsListContainer.removeAllViews();
        String q = filter == null ? "" : filter.trim().toLowerCase(Locale.US);
        List<RemoteTransport.AppEntry> filtered = new ArrayList<>();
        for (RemoteTransport.AppEntry a : cachedApps) {
            if (q.isEmpty() || a.label.toLowerCase(Locale.US).contains(q) || a.packageName.toLowerCase(Locale.US).contains(q)) {
                filtered.add(a);
            }
        }
        int[] palette = {0xFF0EA5E9, 0xFFF97316, 0xFF8B5CF6, 0xFF10B981, 0xFFEC4899, 0xFF3B82F6};
        for (int i = 0; i < filtered.size(); i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.setMargins(0, 0, 0, dp(10));
            row.setLayoutParams(rlp);

            for (int c = 0; c < 2; c++) {
                if (i + c < filtered.size()) {
                    RemoteTransport.AppEntry app = filtered.get(i + c);
                    LinearLayout card = new LinearLayout(this);
                    card.setOrientation(LinearLayout.HORIZONTAL);
                    card.setGravity(Gravity.CENTER_VERTICAL);
                    card.setBackgroundResource(R.drawable.bg_btn_dark);
                    card.setPadding(dp(12), dp(12), dp(12), dp(12));
                    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(64), 1f);
                    if (c == 1) clp.setMargins(dp(10), 0, 0, 0);
                    card.setLayoutParams(clp);

                    TextView badge = new TextView(this);
                    badge.setText(app.label.isEmpty() ? "?" : app.label.substring(0, 1).toUpperCase(Locale.US));
                    badge.setGravity(Gravity.CENTER);
                    badge.setTextColor(0xFFFFFFFF);
                    badge.setTextSize(16f);
                    GradientDrawable gd = new GradientDrawable();
                    gd.setShape(GradientDrawable.OVAL);
                    gd.setColor(palette[(i + c) % palette.length]);
                    badge.setBackground(gd);
                    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(36), dp(36));
                    badge.setLayoutParams(blp);

                    LinearLayout info = new LinearLayout(this);
                    info.setOrientation(LinearLayout.VERTICAL);
                    LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    ilp.setMargins(dp(10), 0, 0, 0);
                    info.setLayoutParams(ilp);

                    TextView title = new TextView(this);
                    title.setText(app.label);
                    title.setTextColor(getColor(R.color.text_primary));
                    title.setTextSize(13f);
                    title.setMaxLines(1);

                    TextView pkg = new TextView(this);
                    pkg.setText(app.packageName);
                    pkg.setTextColor(getColor(R.color.text_muted));
                    pkg.setTextSize(10f);
                    pkg.setMaxLines(1);

                    info.addView(title);
                    info.addView(pkg);
                    card.addView(badge);
                    card.addView(info);

                    card.setOnClickListener(v -> {
                        haptic(v);
                        controller.launchApp(app.component);
                        showToast("Launching " + app.label);
                    });
                    card.setOnLongClickListener(v -> {
                        showAppOptions(app);
                        return true;
                    });
                    row.addView(card);
                } else {
                    View spacer = new View(this);
                    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(64), 1f);
                    slp.setMargins(dp(10), 0, 0, 0);
                    spacer.setLayoutParams(slp);
                    row.addView(spacer);
                }
            }
            appsListContainer.addView(row);
        }
    }

    private void showAppOptions(RemoteTransport.AppEntry app) {
        new AlertDialog.Builder(this)
                .setTitle(app.label)
                .setItems(new String[]{"Launch App", "Force Stop App", "Open App Settings on TV"}, (d, which) -> {
                    if (which == 0) controller.launchApp(app.component);
                    else if (which == 1) {
                        controller.forceStopApp(app.packageName);
                        showToast("Force stopped " + app.label);
                    } else if (which == 2) {
                        controller.openAppInfo(app.packageName);
                    }
                })
                .show();
    }

    private void setupToolsAndScreen() {
        findViewById(R.id.btnLaunchLiveStream).setOnClickListener(v -> {
            haptic(v);
            startActivity(new Intent(this, LiveStreamActivity.class));
        });
        findViewById(R.id.btnCaptureScreen).setOnClickListener(v -> captureTvScreen(false));
        btnAutoScreen.setOnClickListener(v -> {
            autoScreenEnabled = !autoScreenEnabled;
            btnAutoScreen.setText(autoScreenEnabled ? "Auto: ON" : "Auto: OFF");
            btnAutoScreen.setBackgroundResource(autoScreenEnabled ? R.drawable.bg_pill_active : R.drawable.bg_pill);
            handler.removeCallbacks(autoScreenRunnable);
            if (autoScreenEnabled) handler.post(autoScreenRunnable);
        });

        findViewById(R.id.btnActionWake).setOnClickListener(v -> { haptic(v); controller.sendKey(KeyEvent.KEYCODE_WAKEUP); });
        findViewById(R.id.btnActionSleep).setOnClickListener(v -> { haptic(v); controller.sendKey(KeyEvent.KEYCODE_SLEEP); });
        findViewById(R.id.btnActionHud).setOnClickListener(v -> { haptic(v); controller.openHud(); });
        findViewById(R.id.btnActionWifi).setOnClickListener(v -> { haptic(v); controller.openSettings("android.settings.WIFI_SETTINGS"); });
        findViewById(R.id.btnActionDisplay).setOnClickListener(v -> { haptic(v); controller.openSettings("android.settings.DISPLAY_SETTINGS"); });
        findViewById(R.id.btnActionReboot).setOnClickListener(v -> {
            new AlertDialog.Builder(this)
                    .setTitle("Restart Fire Stick?")
                    .setMessage("Your Fire TV Stick will reboot now.")
                    .setPositiveButton("Restart", (d, w) -> controller.rebootStick())
                    .setNegativeButton("Cancel", null)
                    .show();
        });

        findViewById(R.id.btnSleep15).setOnClickListener(v -> startSleepTimer(15));
        findViewById(R.id.btnSleep30).setOnClickListener(v -> startSleepTimer(30));
        findViewById(R.id.btnSleep60).setOnClickListener(v -> startSleepTimer(60));
        findViewById(R.id.btnSleep90).setOnClickListener(v -> startSleepTimer(90));
        findViewById(R.id.btnSleepCancel).setOnClickListener(v -> {
            sleepTargetMs = 0L;
            handler.removeCallbacks(sleepTickRunnable);
            sleepTimerStatus.setText("Off");
        });

        findViewById(R.id.btnOpenConnectDialog).setOnClickListener(v -> showConnectionDialog());

        View irCard = findViewById(R.id.irBlasterCard);
        IrBlasterHelper ir = controller.getIrHelper();
        if (ir != null && ir.isAvailable()) {
            irCard.setVisibility(View.VISIBLE);
            Button btnIrBrand = findViewById(R.id.btnIrBrand);
            btnIrBrand.setText(controller.getIrBrand().displayName + " ▾");
            btnIrBrand.setOnClickListener(v -> {
                IrBlasterHelper.TvBrand[] brands = IrBlasterHelper.TvBrand.values();
                String[] names = new String[brands.length];
                for (int i = 0; i < brands.length; i++) names[i] = brands[i].displayName;
                new AlertDialog.Builder(this)
                        .setTitle("Select TV Brand (IR Blaster)")
                        .setItems(names, (d, which) -> {
                            controller.setIrBrand(brands[which]);
                            btnIrBrand.setText(brands[which].displayName + " ▾");
                        })
                        .show();
            });
            findViewById(R.id.btnIrPower).setOnClickListener(v -> { haptic(v); ir.send(controller.getIrBrand(), IrBlasterHelper.IrButton.POWER); });
            findViewById(R.id.btnIrVolDown).setOnClickListener(v -> { haptic(v); ir.send(controller.getIrBrand(), IrBlasterHelper.IrButton.VOL_DOWN); });
            findViewById(R.id.btnIrMute).setOnClickListener(v -> { haptic(v); ir.send(controller.getIrBrand(), IrBlasterHelper.IrButton.MUTE); });
            findViewById(R.id.btnIrVolUp).setOnClickListener(v -> { haptic(v); ir.send(controller.getIrBrand(), IrBlasterHelper.IrButton.VOL_UP); });
            findViewById(R.id.btnIrInput).setOnClickListener(v -> { haptic(v); ir.send(controller.getIrBrand(), IrBlasterHelper.IrButton.INPUT); });
        } else {
            irCard.setVisibility(View.GONE);
        }
    }

    private void startSleepTimer(int minutes) {
        sleepTargetMs = System.currentTimeMillis() + minutes * 60_000L;
        handler.removeCallbacks(sleepTickRunnable);
        handler.post(sleepTickRunnable);
        showToast("TV sleep timer set for " + minutes + " min");
    }

    private void captureTvScreen(boolean silent) {
        if (!silent) screenStatusLabel.setText("Capturing TV screen...");
        controller.captureScreen(new RemoteController.DataCallback<byte[]>() {
            @Override
            public void onSuccess(byte[] result) {
                Bitmap bmp = BitmapFactory.decodeByteArray(result, 0, result.length);
                if (bmp != null) {
                    tvScreenImage.setImageBitmap(bmp);
                    screenStatusLabel.setText("Updated (" + bmp.getWidth() + "x" + bmp.getHeight() + ")");
                } else if (!silent) {
                    screenStatusLabel.setText("Could not decode TV screenshot");
                }
            }

            @Override
            public void onError(String error) {
                if (!silent) screenStatusLabel.setText("Capture failed: " + error);
            }
        });
    }

    private void setupBottomNavAndQuickBar() {
        findViewById(R.id.navRemote).setOnClickListener(v -> switchTab(0));
        findViewById(R.id.navKeyboard).setOnClickListener(v -> switchTab(1));
        findViewById(R.id.navApps).setOnClickListener(v -> switchTab(2));
        findViewById(R.id.navTools).setOnClickListener(v -> switchTab(3));

        findViewById(R.id.quickBarVoice).setOnClickListener(v -> {
            haptic(v);
            toggleInAppVoice();
        });
        findViewById(R.id.quickBarKeyboard).setOnClickListener(v -> {
            haptic(v);
            switchTab(1);
            remoteEditText.post(() -> {
                remoteEditText.requestFocus();
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(remoteEditText, InputMethodManager.SHOW_IMPLICIT);
            });
        });
        findViewById(R.id.quickBarSearch).setOnClickListener(v -> {
            haptic(v);
            showQuickTvSearchDialog();
        });
        findViewById(R.id.quickBarStream).setOnClickListener(v -> {
            haptic(v);
            startActivity(new Intent(this, LiveStreamActivity.class));
        });
    }

    private void switchTab(int idx) {
        pageRemote.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        pageKeyboard.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        pageApps.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
        pageTools.setVisibility(idx == 3 ? View.VISIBLE : View.GONE);

        int active = getColor(R.color.accent_cyan);
        int idle = getColor(R.color.text_secondary);

        navRemoteIcon.setColorFilter(idx == 0 ? active : idle);
        navRemoteLabel.setTextColor(idx == 0 ? active : idle);
        navKeyboardIcon.setColorFilter(idx == 1 ? active : idle);
        navKeyboardLabel.setTextColor(idx == 1 ? active : idle);
        navAppsIcon.setColorFilter(idx == 2 ? active : idle);
        navAppsLabel.setTextColor(idx == 2 ? active : idle);
        navToolsIcon.setColorFilter(idx == 3 ? active : idle);
        navToolsLabel.setTextColor(idx == 3 ? active : idle);

        if (idx == 2 && cachedApps.isEmpty() && controller.getState() == RemoteTransport.State.CONNECTED) {
            refreshAppsList();
        }
        if (idx == 3) {
            updateDiagnostics();
        }
    }

    private void showQuickTvSearchDialog() {
        EditText input = new EditText(this);
        input.setHint("Type or keyboard-mic search query...");
        input.setPadding(dp(16), dp(14), dp(16), dp(14));
        new AlertDialog.Builder(this)
                .setTitle("Fire TV Global Search")
                .setView(input)
                .setPositiveButton("Search TV", (d, w) -> controller.openFireSearch(input.getText().toString()))
                .setNeutralButton("Search YouTube", (d, w) -> controller.searchYoutube(input.getText().toString()))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showPowerMenu() {
        new AlertDialog.Builder(this)
                .setTitle("Fire TV Power")
                .setItems(new String[]{"Wake TV", "Sleep TV", "Open Quick Settings HUD", "Restart Fire Stick"}, (d, which) -> {
                    if (which == 0) controller.sendKey(KeyEvent.KEYCODE_WAKEUP);
                    else if (which == 1) controller.sendKey(KeyEvent.KEYCODE_SLEEP);
                    else if (which == 2) controller.openHud();
                    else if (which == 3) controller.rebootStick();
                })
                .show();
    }

    private boolean ensureBtPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
                    || checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED
                    || checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{
                        Manifest.permission.BLUETOOTH_CONNECT,
                        Manifest.permission.BLUETOOTH_ADVERTISE,
                        Manifest.permission.BLUETOOTH_SCAN
                }, REQ_BT_PERMS);
                return false;
            }
        }
        return true;
    }

    private void showConnectionDialog() {
        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(12), dp(18), dp(10));
        sv.addView(root);

        RadioGroup rg = new RadioGroup(this);
        RadioButton rbAdb = new RadioButton(this);
        rbAdb.setText("Direct Wi-Fi ADB (Fastest + Apps & Screenshot)");
        RadioButton rbBt = new RadioButton(this);
        rbBt.setText("Bluetooth HID Hardware Remote (Zero ADB · Works with Wi-Fi OFF)");
        RadioButton rbBridge = new RadioButton(this);
        rbBridge.setText("Laptop Bridge HTTP (Relays via Laptop)");
        rg.addView(rbAdb);
        rg.addView(rbBt);
        rg.addView(rbBridge);

        String mode = controller.getMode();
        rbAdb.setChecked(RemoteController.MODE_ADB.equals(mode));
        rbBt.setChecked(RemoteController.MODE_BT.equals(mode));
        rbBridge.setChecked(RemoteController.MODE_BRIDGE.equals(mode));
        root.addView(rg);

        TextView discLabel = new TextView(this);
        discLabel.setText("Discovered Wi-Fi Fire TVs (tap to fill):");
        discLabel.setPadding(0, dp(10), 0, dp(4));
        discLabel.setTextSize(12f);
        root.addView(discLabel);

        discoveredContainer = new LinearLayout(this);
        discoveredContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(discoveredContainer);

        EditText hostEt = new EditText(this);
        hostEt.setHint("TV / Stick IP (e.g. 192.168.1.100)");
        hostEt.setText(controller.getAdbHost());
        root.addView(hostEt);

        EditText portEt = new EditText(this);
        portEt.setHint("ADB Port (default 5555)");
        portEt.setText(String.valueOf(controller.getAdbPort()));
        root.addView(portEt);

        TextView btLabel = new TextView(this);
        btLabel.setText("Bluetooth HID (No ADB needed once paired in TV Bluetooth Settings):");
        btLabel.setPadding(0, dp(10), 0, dp(4));
        btLabel.setTextSize(12f);
        root.addView(btLabel);

        EditText btAddrEt = new EditText(this);
        btAddrEt.setHint("Paired TV Bluetooth MAC (optional, auto-picks if paired)");
        btAddrEt.setText(controller.getBtAddress());
        root.addView(btAddrEt);

        LinearLayout btBondedList = new LinearLayout(this);
        btBondedList.setOrientation(LinearLayout.VERTICAL);
        root.addView(btBondedList);
        try {
            if (Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
                BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
                BluetoothAdapter ba = bm != null ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();
                if (ba != null) {
                    for (BluetoothDevice dev : ba.getBondedDevices()) {
                        Button b = new Button(this);
                        b.setAllCaps(false);
                        b.setTextSize(12f);
                        String nm = dev.getName() != null ? dev.getName() : "Device";
                        b.setText("BT Paired: " + nm + " (" + dev.getAddress() + ")");
                        b.setOnClickListener(v -> {
                            btAddrEt.setText(dev.getAddress());
                            rbBt.setChecked(true);
                        });
                        btBondedList.addView(b);
                    }
                }
            }
        } catch (Exception ignored) {}

        Button btnDiscoverable = new Button(this);
        btnDiscoverable.setAllCaps(false);
        btnDiscoverable.setText("Make Phone Bluetooth Discoverable (120s) for TV Pairing");
        btnDiscoverable.setTextSize(12f);
        btnDiscoverable.setOnClickListener(v -> {
            if (!ensureBtPermissions()) return;
            rbBt.setChecked(true);
            controller.saveAndConnectBluetooth(btAddrEt.getText().toString());
            Intent discIntent = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
            discIntent.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120);
            startActivity(discIntent);
        });
        root.addView(btnDiscoverable);

        EditText bridgeEt = new EditText(this);
        bridgeEt.setHint("Laptop Bridge URL (e.g. http://192.168.1.10:8765)");
        bridgeEt.setText(controller.getBridgeUrl());
        root.addView(bridgeEt);

        TextView fpTv = new TextView(this);
        fpTv.setText("Phone ADB RSA MD5 Fingerprint:\n" + controller.getFingerprint());
        fpTv.setTextSize(11f);
        fpTv.setPadding(0, dp(10), 0, 0);
        root.addView(fpTv);

        discoveredContainer.setTag(new EditText[]{hostEt, portEt});
        populateDiscovered(controller.getDiscoveredDevices());

        activeConnectDialog = new AlertDialog.Builder(this)
                .setTitle("Fire Stick Connection")
                .setView(sv)
                .setPositiveButton("Connect", (d, w) -> {
                    if (rbBt.isChecked()) {
                        if (ensureBtPermissions()) {
                            controller.saveAndConnectBluetooth(btAddrEt.getText().toString());
                        } else {
                            controller.setBtConfig(btAddrEt.getText().toString());
                        }
                    } else if (rbBridge.isChecked()) {
                        controller.saveAndConnectBridge(bridgeEt.getText().toString());
                    } else {
                        int port = 5555;
                        try { port = Integer.parseInt(portEt.getText().toString().trim()); } catch (Exception ignored) {}
                        controller.saveAndConnectAdb(hostEt.getText().toString(), port);
                    }
                })
                .setNeutralButton("Re-Scan Wi-Fi", (d, w) -> {
                    controller.startDiscovery();
                    showToast("Scanning Wi-Fi for Fire Stick...");
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void updateDiagnostics() {
        if (diagText == null) return;
        String mode = controller.getMode();
        String target = RemoteController.MODE_BRIDGE.equals(mode)
                ? controller.getBridgeUrl()
                : (RemoteController.MODE_BT.equals(mode)
                        ? ("Bluetooth HID " + (controller.getBtAddress().isEmpty() ? "(Auto)" : controller.getBtAddress()))
                        : (controller.getAdbHost() + ":" + controller.getAdbPort()));
        diagText.setText(
                "Mode: " + mode.toUpperCase(Locale.US)
                + "\nTarget: " + target
                + "\nState: " + controller.getState().name()
                + "\nPhone RSA MD5: " + controller.getFingerprint()
        );
    }

    @Override
    public void onConnectionState(RemoteTransport.State state, String detail) {
        statusText.setText(detail);
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        if (state == RemoteTransport.State.CONNECTED) {
            dot.setColor(getColor(R.color.accent_green));
            if (cachedApps.isEmpty()) refreshAppsList();
        } else if (state == RemoteTransport.State.AWAITING_TV_APPROVAL || state == RemoteTransport.State.CONNECTING) {
            dot.setColor(getColor(R.color.accent_orange));
            if (state == RemoteTransport.State.AWAITING_TV_APPROVAL) {
                showToast("Look at your TV screen and approve USB Debugging!");
            }
        } else {
            dot.setColor(getColor(R.color.accent_red));
            latencyText.setText("");
        }
        statusDot.setBackground(dot);
        updateDiagnostics();
    }

    @Override
    public void onLatency(long ms) {
        latencyText.setText(ms + "ms");
    }

    @Override
    public void onToast(String message) {
        showToast(message);
    }

    @Override
    public void onDiscoveredHosts(List<RemoteController.DiscoveredDevice> devices) {
        if (discoveredContainer == null || activeConnectDialog == null || !activeConnectDialog.isShowing()) return;
        populateDiscovered(devices);
    }

    private void populateDiscovered(List<RemoteController.DiscoveredDevice> devices) {
        if (discoveredContainer == null) return;
        EditText[] fields = (EditText[]) discoveredContainer.getTag();
        discoveredContainer.removeAllViews();
        for (RemoteController.DiscoveredDevice dev : devices) {
            Button b = new Button(this);
            b.setAllCaps(false);
            b.setText("Tap to use: " + dev.name + " (" + dev.host + ":" + dev.port + ")");
            b.setTextSize(12f);
            b.setOnClickListener(v -> {
                if (fields != null) {
                    fields[0].setText(dev.host);
                    fields[1].setText(String.valueOf(dev.port));
                }
            });
            discoveredContainer.addView(b);
        }
    }

    private void showToast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private void haptic(View v) {
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
