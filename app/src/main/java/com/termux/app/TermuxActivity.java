package com.termux.app;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.view.ContextMenu;
import android.view.ContextMenu.ContextMenuInfo;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ListView;
import android.widget.RelativeLayout;
import android.graphics.Color;
import android.graphics.Typeface;
import android.widget.Toast;
import androidx.core.content.res.ResourcesCompat;

import com.termux.R;
import com.termux.app.api.file.FileReceiverActivity;
import com.termux.app.terminal.TermuxActivityRootView;
import com.termux.app.terminal.TermuxTerminalSessionActivityClient;
import com.termux.app.terminal.io.TermuxTerminalExtraKeys;
import com.termux.shared.activities.ReportActivity;
import com.termux.shared.activity.ActivityUtils;
import com.termux.shared.activity.media.AppCompatActivityUtils;
import com.termux.shared.data.IntentUtils;
import com.termux.shared.android.PermissionUtils;
import com.termux.shared.data.DataUtils;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.TermuxConstants.TERMUX_APP.TERMUX_ACTIVITY;
import com.termux.app.activities.HelpActivity;
import com.termux.app.activities.CodeEditorActivity;
import com.termux.app.activities.SettingsActivity;
import com.termux.shared.termux.crash.TermuxCrashUtils;
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences;
import com.termux.app.terminal.TermuxSessionsListViewController;
import com.termux.app.terminal.io.TerminalToolbarViewPager;
import com.termux.app.terminal.TermuxTerminalViewClient;
import com.termux.shared.termux.extrakeys.ExtraKeysView;
import com.termux.shared.termux.interact.TextInputDialogUtils;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxUtils;
import com.termux.shared.termux.settings.properties.TermuxAppSharedProperties;
import com.termux.shared.termux.theme.TermuxThemeUtils;
import com.termux.shared.theme.NightMode;
import com.termux.shared.view.ViewUtils;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalSessionClient;
import com.termux.view.TerminalView;
import com.termux.view.TerminalViewClient;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.viewpager.widget.ViewPager;

import java.util.Arrays;
import android.app.Dialog;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Window;
import android.widget.TextView;
import androidx.activity.OnBackPressedCallback;
import androidx.core.view.GravityCompat;
import androidx.core.view.ViewCompat;
import androidx.customview.widget.ViewDragHelper;
import com.google.android.material.card.MaterialCardView;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * A terminal emulator activity.
 * <p/>
 * See
 * <ul>
 * <li>http://www.mongrel-phones.com.au/default/how_to_make_a_local_service_and_bind_to_it_in_android</li>
 * <li>https://code.google.com/p/android/issues/detail?id=6426</li>
 * </ul>
 * about memory leaks.
 */
public final class TermuxActivity extends AppCompatActivity implements ServiceConnection {

    /**
     * The connection to the {@link TermuxService}. Requested in {@link #onCreate(Bundle)} with a call to
     * {@link #bindService(Intent, ServiceConnection, int)}, and obtained and stored in
     * {@link #onServiceConnected(ComponentName, IBinder)}.
     */
    TermuxService mTermuxService;

    /**
     * The {@link TerminalView} shown in  {@link TermuxActivity} that displays the terminal.
     */
    TerminalView mTerminalView;

    /**
     *  The {@link TerminalViewClient} interface implementation to allow for communication between
     *  {@link TerminalView} and {@link TermuxActivity}.
     */
    TermuxTerminalViewClient mTermuxTerminalViewClient;

    /**
     *  The {@link TerminalSessionClient} interface implementation to allow for communication between
     *  {@link TerminalSession} and {@link TermuxActivity}.
     */
    TermuxTerminalSessionActivityClient mTermuxTerminalSessionActivityClient;

    /**
     * Termux app shared preferences manager.
     */
    private TermuxAppSharedPreferences mPreferences;

    /**
     * Termux app SharedProperties loaded from termux.properties
     */
    private TermuxAppSharedProperties mProperties;

    /**
     * The root view of the {@link TermuxActivity}.
     */
    TermuxActivityRootView mTermuxActivityRootView;

    /**
     * The space at the bottom of {@link @mTermuxActivityRootView} of the {@link TermuxActivity}.
     */
    View mTermuxActivityBottomSpaceView;

    /**
     * The terminal extra keys view.
     */
    ExtraKeysView mExtraKeysView;

    /**
     * The client for the {@link #mExtraKeysView}.
     */
    TermuxTerminalExtraKeys mTermuxTerminalExtraKeys;

    /**
     * The termux sessions list controller.
     */
    TermuxSessionsListViewController mTermuxSessionListViewController;

    /**
     * The {@link TermuxActivity} broadcast receiver for various things like terminal style configuration changes.
     */
    private final BroadcastReceiver mTermuxActivityBroadcastReceiver = new TermuxActivityBroadcastReceiver();

    /**
     * The last toast shown, used cancel current toast before showing new in {@link #showToast(String, boolean)}.
     */
    Toast mLastToast;

    /**
     * If between onResume() and onStop(). Note that only one session is in the foreground of the terminal view at the
     * time, so if the session causing a change is not in the foreground it should probably be treated as background.
     */
    private boolean mIsVisible;

    /**
     * If onResume() was called after onCreate().
     */
    private boolean mIsOnResumeAfterOnCreate = false;

    /**
     * If activity was restarted like due to call to {@link #recreate()} after receiving
     * {@link TERMUX_ACTIVITY#ACTION_RELOAD_STYLE}, system dark night mode was changed or activity
     * was killed by android.
     */
    private boolean mIsActivityRecreated = false;

    /**
     * The {@link TermuxActivity} is in an invalid state and must not be run.
     */
    private boolean mIsInvalidState;

    private int mNavBarHeight;

    private float mTerminalToolbarDefaultHeight;


    private static final int CONTEXT_MENU_SELECT_URL_ID = 0;
    private static final int CONTEXT_MENU_SHARE_TRANSCRIPT_ID = 1;
    private static final int CONTEXT_MENU_SHARE_SELECTED_TEXT = 10;
    private static final int CONTEXT_MENU_AUTOFILL_USERNAME = 11;
    private static final int CONTEXT_MENU_AUTOFILL_PASSWORD = 2;
    private static final int CONTEXT_MENU_RESET_TERMINAL_ID = 3;
    private static final int CONTEXT_MENU_KILL_PROCESS_ID = 4;
    private static final int CONTEXT_MENU_STYLING_ID = 5;
    private static final int CONTEXT_MENU_TOGGLE_KEEP_SCREEN_ON = 6;
    private static final int CONTEXT_MENU_HELP_ID = 7;
    private static final int CONTEXT_MENU_SETTINGS_ID = 8;
    private static final int CONTEXT_MENU_REPORT_ID = 9;

    private static final String ARG_TERMINAL_TOOLBAR_TEXT_INPUT = "terminal_toolbar_text_input";
    private static final String ARG_ACTIVITY_RECREATED = "activity_recreated";

    private static final String LOG_TAG = "TermuxActivity";

    @Override
    public void onCreate(Bundle savedInstanceState) {
        Logger.logDebug(LOG_TAG, "onCreate");
        mIsOnResumeAfterOnCreate = true;

        if (savedInstanceState != null)
            mIsActivityRecreated = savedInstanceState.getBoolean(ARG_ACTIVITY_RECREATED, false);

        // Delete ReportInfo serialized object files from cache older than 14 days
        ReportActivity.deleteReportInfoFilesOlderThanXDays(this, 14, false);

        // Load Termux app SharedProperties from disk
        mProperties = TermuxAppSharedProperties.getProperties();
        reloadProperties();

        setActivityTheme();

        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_termux);

        // Load termux shared preferences
        // This will also fail if TermuxConstants.TERMUX_PACKAGE_NAME does not equal applicationId
        mPreferences = TermuxAppSharedPreferences.build(this, true);
        if (mPreferences == null) {
            // An AlertDialog should have shown to kill the app, so we don't continue running activity code
            mIsInvalidState = true;
            return;
        }

        setMargins();

        mTermuxActivityRootView = findViewById(R.id.activity_termux_root_view);
        mTermuxActivityRootView.setActivity(this);
        mTermuxActivityBottomSpaceView = findViewById(R.id.activity_termux_bottom_space_view);
        mTermuxActivityRootView.setOnApplyWindowInsetsListener(new TermuxActivityRootView.WindowInsetsListener());

        View content = findViewById(android.R.id.content);
        content.setOnApplyWindowInsetsListener((v, insets) -> {
            mNavBarHeight = insets.getSystemWindowInsetBottom();
            return insets;
        });

        if (mProperties.isUsingFullScreen()) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        }

        setTermuxTerminalViewAndClients();

        setTerminalToolbarView(savedInstanceState);

        setSettingsButtonView();

        setNewSessionButtonView();

        setToggleKeyboardView();
        setupTermux2MinimalUi();

        registerForContextMenu(mTerminalView);

        FileReceiverActivity.updateFileReceiverActivityComponentsState(this);

        try {
            // Start the {@link TermuxService} and make it run regardless of who is bound to it
            Intent serviceIntent = new Intent(this, TermuxService.class);
            startService(serviceIntent);

            // Attempt to bind to the service, this will call the {@link #onServiceConnected(ComponentName, IBinder)}
            // callback if it succeeds.
            if (!bindService(serviceIntent, this, 0))
                throw new RuntimeException("bindService() failed");
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG,"TermuxActivity failed to start TermuxService", e);
            Logger.showToast(this,
                getString(e.getMessage() != null && e.getMessage().contains("app is in background") ?
                    R.string.error_termux_service_start_failed_bg : R.string.error_termux_service_start_failed_general),
                true);
            mIsInvalidState = true;
            return;
        }

        // Send the {@link TermuxConstants#BROADCAST_TERMUX_OPENED} broadcast to notify apps that Termux
        // app has been opened.
        TermuxUtils.sendTermuxOpenedBroadcast(this);
    }

    @Override
    public void onStart() {
        super.onStart();

        Logger.logDebug(LOG_TAG, "onStart");

        if (mIsInvalidState) return;

        mIsVisible = true;

        if (mTermuxTerminalSessionActivityClient != null)
            mTermuxTerminalSessionActivityClient.onStart();

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onStart();

        if (mPreferences.isTerminalMarginAdjustmentEnabled())
            addTermuxActivityRootViewGlobalLayoutListener();

        registerTermuxActivityBroadcastReceiver();
    }

    @Override
    public void onResume() {
        super.onResume();

        Logger.logVerbose(LOG_TAG, "onResume");

        if (mIsInvalidState) return;

        if (mTermuxTerminalSessionActivityClient != null)
            mTermuxTerminalSessionActivityClient.onResume();

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onResume();

        // Check if a crash happened on last run of the app or if a plugin crashed and show a
        // notification with the crash details if it did
        TermuxCrashUtils.notifyAppCrashFromCrashLogFile(this, LOG_TAG);

        mIsOnResumeAfterOnCreate = false;
    }

    @Override
    protected void onStop() {
        super.onStop();

        Logger.logDebug(LOG_TAG, "onStop");

        if (mIsInvalidState) return;

        mIsVisible = false;

        if (mTermuxTerminalSessionActivityClient != null)
            mTermuxTerminalSessionActivityClient.onStop();

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onStop();

        removeTermuxActivityRootViewGlobalLayoutListener();

        unregisterTermuxActivityBroadcastReceiver();
        getDrawer().closeDrawers();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();

        Logger.logDebug(LOG_TAG, "onDestroy");
        mTermux2IoExecutor.shutdownNow();

        if (mIsInvalidState) return;

        if (mTermuxService != null) {
            // Do not leave service and session clients with references to activity.
            mTermuxService.unsetTermuxTerminalSessionClient();
            mTermuxService = null;
        }

        try {
            unbindService(this);
        } catch (Exception e) {
            // ignore.
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle savedInstanceState) {
        Logger.logVerbose(LOG_TAG, "onSaveInstanceState");

        super.onSaveInstanceState(savedInstanceState);
        saveTerminalToolbarTextInput(savedInstanceState);
        savedInstanceState.putBoolean(ARG_ACTIVITY_RECREATED, true);
    }





    /**
     * Part of the {@link ServiceConnection} interface. The service is bound with
     * {@link #bindService(Intent, ServiceConnection, int)} in {@link #onCreate(Bundle)} which will cause a call to this
     * callback method.
     */
    @Override
    public void onServiceConnected(ComponentName componentName, IBinder service) {
        Logger.logDebug(LOG_TAG, "onServiceConnected");

        mTermuxService = ((TermuxService.LocalBinder) service).service;

        setTermuxSessionsListView();

        final Intent intent = getIntent();
        setIntent(null);

        if (mTermuxService.isTermuxSessionsEmpty()) {
            if (mIsVisible) {
                TermuxInstaller.setupBootstrapIfNeeded(TermuxActivity.this, () -> {
                    if (mTermuxService == null) return; // Activity might have been destroyed.
                    try {
                        boolean launchFailsafe = false;
                        if (intent != null && intent.getExtras() != null) {
                            launchFailsafe = intent.getExtras().getBoolean(TERMUX_ACTIVITY.EXTRA_FAILSAFE_SESSION, false);
                        }
                        mTermuxTerminalSessionActivityClient.addNewSession(launchFailsafe, null);
                    } catch (WindowManager.BadTokenException e) {
                        // Activity finished - ignore.
                    }
                });
            } else {
                // The service connected while not in foreground - just bail out.
                finishActivityIfNotFinishing();
            }
        } else {
            // If termux was started from launcher "New session" shortcut and activity is recreated,
            // then the original intent will be re-delivered, resulting in a new session being re-added
            // each time.
            if (!mIsActivityRecreated && intent != null && Intent.ACTION_RUN.equals(intent.getAction())) {
                // Android 7.1 app shortcut from res/xml/shortcuts.xml.
                boolean isFailSafe = intent.getBooleanExtra(TERMUX_ACTIVITY.EXTRA_FAILSAFE_SESSION, false);
                mTermuxTerminalSessionActivityClient.addNewSession(isFailSafe, null);
            } else {
                mTermuxTerminalSessionActivityClient.setCurrentSession(mTermuxTerminalSessionActivityClient.getCurrentStoredSessionOrLast());
            }
        }

        // Update the {@link TerminalSession} and {@link TerminalEmulator} clients.
        mTermuxService.setTermuxTerminalSessionClient(mTermuxTerminalSessionActivityClient);
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
        Logger.logDebug(LOG_TAG, "onServiceDisconnected");

        // Respect being stopped from the {@link TermuxService} notification action.
        finishActivityIfNotFinishing();
    }






    private void reloadProperties() {
        mProperties.loadTermuxPropertiesFromDisk();

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onReloadProperties();
    }



    private void setActivityTheme() {
        // Update NightMode.APP_NIGHT_MODE
        TermuxThemeUtils.setAppNightMode(mProperties.getNightMode());

        // Set activity night mode. If NightMode.SYSTEM is set, then android will automatically
        // trigger recreation of activity when uiMode/dark mode configuration is changed so that
        // day or night theme takes affect.
        AppCompatActivityUtils.setNightMode(this, NightMode.getAppNightMode().getName(), true);
    }

    private void setMargins() {
        RelativeLayout relativeLayout = findViewById(R.id.activity_termux_root_relative_layout);
        int marginHorizontal = mProperties.getTerminalMarginHorizontal();
        int marginVertical = mProperties.getTerminalMarginVertical();
        ViewUtils.setLayoutMarginsInDp(relativeLayout, marginHorizontal, marginVertical, marginHorizontal, marginVertical);
    }



    public void addTermuxActivityRootViewGlobalLayoutListener() {
        getTermuxActivityRootView().getViewTreeObserver().addOnGlobalLayoutListener(getTermuxActivityRootView());
    }

    public void removeTermuxActivityRootViewGlobalLayoutListener() {
        if (getTermuxActivityRootView() != null)
            getTermuxActivityRootView().getViewTreeObserver().removeOnGlobalLayoutListener(getTermuxActivityRootView());
    }



    private void setTermuxTerminalViewAndClients() {
        // Set termux terminal view and session clients
        mTermuxTerminalSessionActivityClient = new TermuxTerminalSessionActivityClient(this);
        mTermuxTerminalViewClient = new TermuxTerminalViewClient(this, mTermuxTerminalSessionActivityClient);

        // Set termux terminal view
        mTerminalView = findViewById(R.id.terminal_view);
        mTerminalView.setTerminalViewClient(mTermuxTerminalViewClient);

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onCreate();

        if (mTermuxTerminalSessionActivityClient != null)
            mTermuxTerminalSessionActivityClient.onCreate();
    }

    private void setTermuxSessionsListView() {
        ListView termuxSessionsListView = findViewById(R.id.terminal_sessions_list);
        mTermuxSessionListViewController = new TermuxSessionsListViewController(this, mTermuxService.getTermuxSessions());
        termuxSessionsListView.setAdapter(mTermuxSessionListViewController);
        termuxSessionsListView.setOnItemClickListener(mTermuxSessionListViewController);
        termuxSessionsListView.setOnItemLongClickListener(mTermuxSessionListViewController);
    }



    private void setTerminalToolbarView(Bundle savedInstanceState) {
        mTermuxTerminalExtraKeys = new TermuxTerminalExtraKeys(this, mTerminalView,
            mTermuxTerminalViewClient, mTermuxTerminalSessionActivityClient);

        final ViewPager terminalToolbarViewPager = getTerminalToolbarViewPager();
        if (mPreferences.shouldShowTerminalToolbar()) terminalToolbarViewPager.setVisibility(View.VISIBLE);

        ViewGroup.LayoutParams layoutParams = terminalToolbarViewPager.getLayoutParams();
        mTerminalToolbarDefaultHeight = layoutParams.height;

        setTerminalToolbarHeight();

        String savedTextInput = null;
        if (savedInstanceState != null)
            savedTextInput = savedInstanceState.getString(ARG_TERMINAL_TOOLBAR_TEXT_INPUT);

        terminalToolbarViewPager.setAdapter(new TerminalToolbarViewPager.PageAdapter(this, savedTextInput));
        terminalToolbarViewPager.addOnPageChangeListener(new TerminalToolbarViewPager.OnPageChangeListener(this, terminalToolbarViewPager));
    }

    private void setTerminalToolbarHeight() {
        final ViewPager terminalToolbarViewPager = getTerminalToolbarViewPager();
        if (terminalToolbarViewPager == null) return;

        ViewGroup.LayoutParams layoutParams = terminalToolbarViewPager.getLayoutParams();
        layoutParams.height = Math.round(mTerminalToolbarDefaultHeight *
            (mTermuxTerminalExtraKeys.getExtraKeysInfo() == null ? 0 : mTermuxTerminalExtraKeys.getExtraKeysInfo().getMatrix().length) *
            mProperties.getTerminalToolbarHeightScaleFactor());
        terminalToolbarViewPager.setLayoutParams(layoutParams);
    }

    public void toggleTerminalToolbar() {
        final ViewPager terminalToolbarViewPager = getTerminalToolbarViewPager();
        if (terminalToolbarViewPager == null) return;

        final boolean showNow = mPreferences.toogleShowTerminalToolbar();
        Logger.showToast(this, (showNow ? getString(R.string.msg_enabling_terminal_toolbar) : getString(R.string.msg_disabling_terminal_toolbar)), true);
        terminalToolbarViewPager.setVisibility(showNow ? View.VISIBLE : View.GONE);
        if (showNow && isTerminalToolbarTextInputViewSelected()) {
            // Focus the text input view if just revealed.
            findViewById(R.id.terminal_toolbar_text_input).requestFocus();
        }
    }

    private void saveTerminalToolbarTextInput(Bundle savedInstanceState) {
        if (savedInstanceState == null) return;

        final EditText textInputView = findViewById(R.id.terminal_toolbar_text_input);
        if (textInputView != null) {
            String textInput = textInputView.getText().toString();
            if (!textInput.isEmpty()) savedInstanceState.putString(ARG_TERMINAL_TOOLBAR_TEXT_INPUT, textInput);
        }
    }



    private void setSettingsButtonView() {
        ImageButton settingsButton = findViewById(R.id.settings_button);
        settingsButton.setOnClickListener(v -> {
            ActivityUtils.startActivity(this, new Intent(this, SettingsActivity.class));
        });
    }

    private void setNewSessionButtonView() {
        View newSessionButton = findViewById(R.id.new_session_button);
        newSessionButton.setOnClickListener(v -> mTermuxTerminalSessionActivityClient.addNewSession(false, null));
        newSessionButton.setOnLongClickListener(v -> {
            TextInputDialogUtils.textInput(TermuxActivity.this, R.string.title_create_named_session, null,
                R.string.action_create_named_session_confirm, text -> mTermuxTerminalSessionActivityClient.addNewSession(false, text),
                R.string.action_new_session_failsafe, text -> mTermuxTerminalSessionActivityClient.addNewSession(true, text),
                -1, null, null);
            return true;
        });
    }

    private void setToggleKeyboardView() {
        findViewById(R.id.toggle_keyboard_button).setOnClickListener(v -> {
            mTermuxTerminalViewClient.onToggleSoftKeyboardRequest();
            getDrawer().closeDrawers();
        });

        findViewById(R.id.toggle_keyboard_button).setOnLongClickListener(v -> {
            toggleTerminalToolbar();
            return true;
        });
    }





    private static final int DRAWER_EDGE_SIZE_DP = 56;
    private static final int GESTURE_EXCLUSION_WIDTH_DP = 40;
    private static final int GESTURE_EXCLUSION_HEIGHT_DP = 200;
    private static final int BASHRC_PREVIEW_MAX_CHARS = 64 * 1024;
    private static final Pattern BASHRC_DAEMON_PATTERN = Pattern.compile(
        "\\b(nohup|tmux|screen|crontab|pm2|python3?|node|bash|sh)\\b"
    );
    private static final Pattern BASHRC_TRAILING_BG_PATTERN = Pattern.compile("(?<!&)&$");
    private static final String TERMUX2_COLORS_CONTENT =
        "# Termux 2: High-Contrast Monochrome AMOLED (TUI-safe for dialog/termux-change-repo/git)\n" +
        "background=#000000\n" +
        "foreground=#FFFFFF\n" +
        "cursor=#FFFFFF\n" +
        "color0=#000000\n" +
        "color1=#666666\n" +
        "color2=#707070\n" +
        "color3=#7A7A7A\n" +
        "color4=#525252\n" +
        "color5=#626262\n" +
        "color6=#5C5C5C\n" +
        "color7=#D8D8D8\n" +
        "color8=#8A8A8A\n" +
        "color9=#CCCCCC\n" +
        "color10=#D6D6D6\n" +
        "color11=#E0E0E0\n" +
        "color12=#BDBDBD\n" +
        "color13=#CFCFCF\n" +
        "color14=#DCDCDC\n" +
        "color15=#FFFFFF\n";

    private final ExecutorService mTermux2IoExecutor = Executors.newSingleThreadExecutor();
    private OnBackPressedCallback mDrawerBackCallback;
    private boolean mBashrcDrawerListenerAttached = false;
    private volatile BashrcSnapshot mLatestBashrcSnapshot;
    private long mLastBashrcMtime = -1L;
    private long mLastBashrcLength = -1L;

    private MaterialCardView mBashrcSummaryCard;
    private TextView mBashrcStatusBadge;
    private TextView mBashrcSummaryStats;
    private TextView mBashrcSummaryModified;

    private static final class BashrcSnapshot {
        final boolean exists;
        final boolean empty;
        final boolean truncated;
        final int activeLines;
        final int aliasCount;
        final int exportCount;
        final int daemonCount;
        final long lastModifiedMs;
        final String content;
        final String errorMessage;

        BashrcSnapshot(boolean exists, boolean empty, boolean truncated,
                       int activeLines, int aliasCount, int exportCount, int daemonCount,
                       long lastModifiedMs, String content, String errorMessage) {
            this.exists = exists;
            this.empty = empty;
            this.truncated = truncated;
            this.activeLines = activeLines;
            this.aliasCount = aliasCount;
            this.exportCount = exportCount;
            this.daemonCount = daemonCount;
            this.lastModifiedMs = lastModifiedMs;
            this.content = content;
            this.errorMessage = errorMessage;
        }
    }

    private void setupTermux2MinimalUi() {
        final DrawerLayout drawer = getDrawer();
        if (drawer != null) {
            drawer.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED, GravityCompat.START);
            increaseDrawerLeftEdgeSize(drawer, DRAWER_EDGE_SIZE_DP);
            updateLeftEdgeGestureExclusion(drawer);
            drawer.addOnLayoutChangeListener((v, left, top, right, bottom,
                                              oldLeft, oldTop, oldRight, oldBottom) -> {
                if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                    updateLeftEdgeGestureExclusion(drawer);
                }
            });
            setupDrawerBackAndBashrcCallbacks(drawer);
        }

        mBashrcSummaryCard = findViewById(R.id.bashrc_summary_card);
        mBashrcStatusBadge = findViewById(R.id.bashrc_status_badge);
        mBashrcSummaryStats = findViewById(R.id.bashrc_summary_stats);
        mBashrcSummaryModified = findViewById(R.id.bashrc_summary_modified);
        if (mBashrcSummaryCard != null) {
            mBashrcSummaryCard.setOnClickListener(v -> showBashrcViewerDialog());
        }

        applyTermux2TerminalStyling();
        enforceTwoColorBwThemeAsync();
        installTermux2EditorHookAsync();
        refreshBashrcPanelAsync(false);
    }

    private void applyTermux2TerminalStyling() {
        if (mTerminalView == null) return;
        mTerminalView.setBackgroundColor(Color.BLACK);
        try {
            Typeface gsc = ResourcesCompat.getFont(this, R.font.google_sans_code_regular);
            if (gsc != null && mTerminalView.mRenderer != null) {
                mTerminalView.setTypeface(gsc);
            }
        } catch (Throwable ignored) {}
    }

    private void increaseDrawerLeftEdgeSize(@NonNull DrawerLayout drawer, int edgeSizeDp) {
        try {
            Field leftDraggerField = DrawerLayout.class.getDeclaredField("mLeftDragger");
            leftDraggerField.setAccessible(true);
            ViewDragHelper leftDragger = (ViewDragHelper) leftDraggerField.get(drawer);
            if (leftDragger == null) return;

            Field edgeSizeField = ViewDragHelper.class.getDeclaredField("mEdgeSize");
            edgeSizeField.setAccessible(true);
            int currentEdgePx = edgeSizeField.getInt(leftDragger);
            int targetEdgePx = dpToPx(edgeSizeDp);
            if (targetEdgePx > currentEdgePx) {
                edgeSizeField.setInt(leftDragger, targetEdgePx);
            }
        } catch (Exception ignored) {
            // Keep DrawerLayout default edge size if internals change.
        }
    }

    private void updateLeftEdgeGestureExclusion(@NonNull DrawerLayout drawer) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        int height = drawer.getHeight();
        int width = drawer.getWidth();
        if (height <= 0 || width <= 0) return;

        if (drawer.isDrawerOpen(GravityCompat.START)) {
            ViewCompat.setSystemGestureExclusionRects(drawer, Collections.emptyList());
            return;
        }

        int exclWidthPx = Math.min(dpToPx(GESTURE_EXCLUSION_WIDTH_DP), width / 4);
        int maxExclHeightPx = dpToPx(GESTURE_EXCLUSION_HEIGHT_DP);
        int exclHeightPx = Math.min(height, maxExclHeightPx);

        int desiredCenterY = (int) (height * 0.55f);
        int rectTop = Math.max(0, Math.min(height - exclHeightPx, desiredCenterY - exclHeightPx / 2));
        Rect leftEdgeRect = new Rect(0, rectTop, exclWidthPx, rectTop + exclHeightPx);
        try { ViewCompat.setSystemGestureExclusionRects(drawer, Collections.singletonList(leftEdgeRect)); } catch (Throwable ignored) {}
    }

    private void setupDrawerBackAndBashrcCallbacks(@NonNull DrawerLayout drawer) {
        if (mDrawerBackCallback == null) {
            mDrawerBackCallback = new OnBackPressedCallback(drawer.isDrawerOpen(GravityCompat.START)) {
                @Override
                public void handleOnBackPressed() {
                    drawer.closeDrawer(GravityCompat.START);
                }
            };
            getOnBackPressedDispatcher().addCallback(this, mDrawerBackCallback);
        }

        if (!mBashrcDrawerListenerAttached) {
            mBashrcDrawerListenerAttached = true;
            drawer.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
                @Override
                public void onDrawerOpened(@NonNull View drawerView) {
                    if (mDrawerBackCallback != null) mDrawerBackCallback.setEnabled(true);
                    updateLeftEdgeGestureExclusion(drawer);
                    if (drawerView.getId() == R.id.left_drawer) {
                        refreshBashrcPanelAsync(false);
                    }
                }

                @Override
                public void onDrawerClosed(@NonNull View drawerView) {
                    if (mDrawerBackCallback != null) mDrawerBackCallback.setEnabled(false);
                    updateLeftEdgeGestureExclusion(drawer);
                }
            });
        }
    }

    private int dpToPx(int dp) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, dp, getResources().getDisplayMetrics()));
    }

    private void enforceTwoColorBwThemeAsync() {
        if (mTermux2IoExecutor.isShutdown()) return;
        final byte[] expected = TERMUX2_COLORS_CONTENT.getBytes(StandardCharsets.UTF_8);
        final File termuxDir = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".termux");
        final File colorsFile = new File(termuxDir, "colors.properties");

        mTermux2IoExecutor.execute(() -> {
            try {
                if (colorsFile.isFile() && colorsFile.length() == expected.length) {
                    byte[] existing = new byte[expected.length];
                    try (FileInputStream fis = new FileInputStream(colorsFile)) {
                        int read = 0;
                        while (read < expected.length) {
                            int n = fis.read(existing, read, expected.length - read);
                            if (n < 0) break;
                            read += n;
                        }
                        if (read == expected.length && Arrays.equals(existing, expected)) {
                            return; // Already written identically: zero flash write, zero reload
                        }
                    }
                }
                if (!termuxDir.exists() && !termuxDir.mkdirs()) return;

                File tmp = new File(termuxDir, "colors.properties.tmp");
                try (FileOutputStream fos = new FileOutputStream(tmp, false)) {
                    fos.write(expected);
                    fos.getFD().sync();
                }
                if (!tmp.renameTo(colorsFile)) {
                    try (FileOutputStream fos = new FileOutputStream(colorsFile, false)) {
                        fos.write(expected);
                    }
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                }
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        if (mTermuxTerminalSessionActivityClient != null && mTerminalView != null && mTerminalView.mRenderer != null) {
                            mTermuxTerminalSessionActivityClient.checkForFontAndColors();
                        }
                    }
                });
            } catch (Throwable ignored) {}
        });
    }


    private void installTermux2EditorHookAsync() {
        if (mTermux2IoExecutor.isShutdown()) return;
        final String scriptContent =
            "# Termux 2 built-in clean code editor hook (use `nano --real <file>` for classic nano)\n" +
            "t2edit() {\n" +
            "  local target=\"$1\"\n" +
            "  if [ -z \"$target\" ]; then\n" +
            "    target=\"$PWD/untitled.txt\"\n" +
            "  else\n" +
            "    case \"$target\" in\n" +
            "      /*) ;;\n" +
            "      ~*) target=\"$HOME${target#~}\" ;;\n" +
            "      *) target=\"$PWD/$target\" ;;\n" +
            "    esac\n" +
            "  fi\n" +
            "  local am_bin=\"${PREFIX:-/data/data/com.termux/files/usr}/bin/am\"\n" +
            "  if [ -x \"$am_bin\" ]; then\n" +
            "    \"$am_bin\" start -n com.termux/.app.activities.CodeEditorActivity --es file_path \"$target\" >/dev/null 2>&1 && return 0\n" +
            "  fi\n" +
            "  am start -n com.termux/.app.activities.CodeEditorActivity --es file_path \"$target\" >/dev/null 2>&1\n" +
            "}\n" +
            "nano() {\n" +
            "  if [ \"$1\" = \"--real\" ]; then\n" +
            "    shift\n" +
            "    command nano \"$@\"\n" +
            "    return $?\n" +
            "  fi\n" +
            "  for arg in \"$@\"; do\n" +
            "    case \"$arg\" in\n" +
            "      -*) command nano \"$@\"; return $? ;;\n" +
            "    esac\n" +
            "  done\n" +
            "  t2edit \"$1\" || command nano \"$@\"\n" +
            "}\n" +
            "edit() { t2edit \"$@\"; }\n";

        mTermux2IoExecutor.execute(() -> {
            try {
                File termuxDir = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".termux");
                if (!termuxDir.exists() && !termuxDir.mkdirs()) return;

                File hookFile = new File(termuxDir, "t2-editor.sh");
                byte[] expected = scriptContent.getBytes(StandardCharsets.UTF_8);
                boolean needsWrite = !hookFile.isFile() || hookFile.length() != expected.length;
                if (!needsWrite) {
                    byte[] existing = new byte[expected.length];
                    try (FileInputStream fis = new FileInputStream(hookFile)) {
                        int read = 0;
                        while (read < expected.length) {
                            int n = fis.read(existing, read, expected.length - read);
                            if (n < 0) break;
                            read += n;
                        }
                        if (read != expected.length || !Arrays.equals(existing, expected)) {
                            needsWrite = true;
                        }
                    }
                }
                if (needsWrite) {
                    try (FileOutputStream fos = new FileOutputStream(hookFile, false)) {
                        fos.write(expected);
                        fos.getFD().sync();
                    }
                }

                // Append idempotent 1-line hook to $PREFIX/etc/bash.bashrc so `nano` works in every bash session
                File sysBashrc = new File(TermuxConstants.TERMUX_PREFIX_DIR_PATH, "etc/bash.bashrc");
                if (sysBashrc.isFile() && sysBashrc.canWrite()) {
                    StringBuilder sb = new StringBuilder();
                    try (BufferedReader br = new BufferedReader(
                            new InputStreamReader(new FileInputStream(sysBashrc), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) {
                            sb.append(line).append('\n');
                        }
                    }
                    String marker = "# termux2-editor-hook";
                    if (sb.indexOf(marker) < 0) {
                        String hookLine = "\n[ -f \"$HOME/.termux/t2-editor.sh\" ] && . \"$HOME/.termux/t2-editor.sh\" " + marker + "\n";
                        try (FileOutputStream fos = new FileOutputStream(sysBashrc, true)) {
                            fos.write(hookLine.getBytes(StandardCharsets.UTF_8));
                        }
                    }
                }
            } catch (Throwable ignored) {}
        });
    }

    private void refreshBashrcPanelAsync(boolean force) {
        if (mTermux2IoExecutor.isShutdown() || isFinishing() || isDestroyed()) return;
        mTermux2IoExecutor.execute(() -> {
            File bashrc = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".bashrc");
            boolean exists = bashrc.exists() && bashrc.isFile();
            long mtime = exists ? bashrc.lastModified() : -2L;
            long len = exists ? bashrc.length() : -2L;
            if (!force && mLatestBashrcSnapshot != null && mtime == mLastBashrcMtime && len == mLastBashrcLength) {
                return;
            }
            mLastBashrcMtime = mtime;
            mLastBashrcLength = len;

            final BashrcSnapshot snapshot = readAndParseBashrc(bashrc, exists, mtime);
            mLatestBashrcSnapshot = snapshot;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                bindBashrcSummary(snapshot);
            });
        });
    }

    private BashrcSnapshot readAndParseBashrc(@NonNull File bashrc, boolean exists, long lastModified) {
        if (!exists) {
            return new BashrcSnapshot(false, true, false, 0, 0, 0, 0, 0L, "", null);
        }
        int activeLines = 0;
        int aliasCount = 0;
        int exportCount = 0;
        int daemonCount = 0;
        boolean truncated = false;
        StringBuilder preview = new StringBuilder();

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(bashrc), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (preview.length() < BASHRC_PREVIEW_MAX_CHARS) {
                    if (preview.length() > 0) preview.append('\n');
                    int remaining = BASHRC_PREVIEW_MAX_CHARS - preview.length();
                    if (line.length() > remaining) {
                        preview.append(line, 0, remaining);
                        truncated = true;
                    } else {
                        preview.append(line);
                    }
                } else {
                    truncated = true;
                }

                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;

                activeLines++;
                if (trimmed.startsWith("alias ") || trimmed.equals("alias")) aliasCount++;
                if (trimmed.startsWith("export ")) exportCount++;
                if (BASHRC_TRAILING_BG_PATTERN.matcher(trimmed).find()
                        || BASHRC_DAEMON_PATTERN.matcher(trimmed).find()) {
                    daemonCount++;
                }
            }
        } catch (Exception e) {
            return new BashrcSnapshot(true, false, false, 0, 0, 0, 0, lastModified, "", e.getMessage());
        }

        String content = preview.toString();
        return new BashrcSnapshot(
            true, content.trim().isEmpty(), truncated,
            activeLines, aliasCount, exportCount, daemonCount,
            lastModified, content, null
        );
    }

    private void bindBashrcSummary(@NonNull BashrcSnapshot s) {
        if (mBashrcStatusBadge == null || mBashrcSummaryStats == null || mBashrcSummaryModified == null) {
            return;
        }
        if (s.errorMessage != null) {
            mBashrcStatusBadge.setText("ERROR");
            mBashrcSummaryStats.setText("Unable to read .bashrc");
            mBashrcSummaryModified.setText(s.errorMessage);
            return;
        }
        if (!s.exists) {
            mBashrcStatusBadge.setText("MISSING");
            mBashrcSummaryStats.setText("No .bashrc found");
            mBashrcSummaryModified.setText("Tap Edit to create ~/.bashrc");
            return;
        }
        if (s.empty) {
            mBashrcStatusBadge.setText("EMPTY");
            mBashrcSummaryStats.setText("Empty file (0 active lines)");
            mBashrcSummaryModified.setText("Updated " + formatBashrcTimestamp(s.lastModifiedMs));
            return;
        }
        mBashrcStatusBadge.setText("ACTIVE");
        mBashrcSummaryStats.setText(String.format(
            Locale.US,
            "%d lines · %d alias · %d export · %d bg",
            s.activeLines, s.aliasCount, s.exportCount, s.daemonCount
        ));
        mBashrcSummaryModified.setText("Updated " + formatBashrcTimestamp(s.lastModifiedMs));
    }

    private void showBashrcViewerDialog() {
        if (isFinishing() || isDestroyed()) return;

        BashrcSnapshot s = mLatestBashrcSnapshot;
        if (s == null) {
            refreshBashrcPanelAsync(true);
            s = new BashrcSnapshot(false, true, false, 0, 0, 0, 0, 0L, "", null);
        }

        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_bashrc_viewer);

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.90f);
            window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.CENTER);
        }

        TextView tvModified = dialog.findViewById(R.id.bashrc_dialog_modified);
        TextView tvStats = dialog.findViewById(R.id.bashrc_dialog_stats);
        TextView tvContent = dialog.findViewById(R.id.bashrc_dialog_content);
        View btnClose = dialog.findViewById(R.id.bashrc_btn_close);
        View btnReload = dialog.findViewById(R.id.bashrc_btn_reload);
        View btnEdit = dialog.findViewById(R.id.bashrc_btn_edit);

        if (s.errorMessage != null) {
            tvModified.setText("");
            tvStats.setText("Read error");
            tvContent.setText("Unable to read ~/.bashrc:\n" + s.errorMessage);
        } else if (!s.exists) {
            tvModified.setText("not created");
            tvStats.setText("0 active lines");
            tvContent.setText("No .bashrc found at:\n" + TermuxConstants.TERMUX_HOME_DIR_PATH + "/.bashrc");
        } else if (s.empty) {
            tvModified.setText(formatBashrcTimestamp(s.lastModifiedMs));
            tvStats.setText("Empty · 0 active lines");
            tvContent.setText("(empty .bashrc)");
        } else {
            tvModified.setText(formatBashrcTimestamp(s.lastModifiedMs));
            tvStats.setText(String.format(
                Locale.US,
                "%d active · %d alias · %d export · %d bg/daemon",
                s.activeLines, s.aliasCount, s.exportCount, s.daemonCount
            ));
            tvContent.setText(s.truncated
                ? s.content + "\n\n... (preview truncated at 64 KB)"
                : s.content);
        }

        btnClose.setOnClickListener(v -> dialog.dismiss());
        btnReload.setOnClickListener(v -> {
            dialog.dismiss();
            sendBashrcCommandAndCloseDrawer("source ~/.bashrc\n");
        });
        btnEdit.setOnClickListener(v -> {
            dialog.dismiss();
            DrawerLayout drawer = getDrawer();
            if (drawer != null) drawer.closeDrawer(GravityCompat.START);
            String bashrcPath = new File(TermuxConstants.TERMUX_HOME_DIR_PATH, ".bashrc").getAbsolutePath();
            startActivity(CodeEditorActivity.newIntent(TermuxActivity.this, bashrcPath));
        });

        try { dialog.show(); } catch (Throwable ignored) {}
    }

    private void sendBashrcCommandAndCloseDrawer(@NonNull String command) {
        DrawerLayout drawer = getDrawer();
        if (drawer != null) {
            drawer.closeDrawer(GravityCompat.START);
        }
        TerminalSession session = getCurrentSession();
        if (session == null) {
            Toast.makeText(this, "No active terminal session", Toast.LENGTH_SHORT).show();
            return;
        }
        session.write(command);
    }

    private String formatBashrcTimestamp(long millis) {
        if (millis <= 0L) return "unknown";
        return new SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(new Date(millis));
    }

    @Override
    public void onBackPressed() {
        DrawerLayout drawer = getDrawer();
        if (drawer != null && drawer.isDrawerOpen(GravityCompat.START)) {
            drawer.closeDrawer(GravityCompat.START);
        } else {
            finishActivityIfNotFinishing();
        }
    }

    public void finishActivityIfNotFinishing() {
        // prevent duplicate calls to finish() if called from multiple places
        if (!TermuxActivity.this.isFinishing()) {
            finish();
        }
    }

    /** Show a toast and dismiss the last one if still visible. */
    public void showToast(String text, boolean longDuration) {
        if (text == null || text.isEmpty()) return;
        if (mLastToast != null) mLastToast.cancel();
        mLastToast = Toast.makeText(TermuxActivity.this, text, longDuration ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) mLastToast.setGravity(Gravity.TOP, 0, 0);
        mLastToast.show();
    }



    @Override
    public void onCreateContextMenu(ContextMenu menu, View v, ContextMenuInfo menuInfo) {
        TerminalSession currentSession = getCurrentSession();
        if (currentSession == null) return;

        boolean autoFillEnabled = mTerminalView.isAutoFillEnabled();

        menu.add(Menu.NONE, CONTEXT_MENU_SELECT_URL_ID, Menu.NONE, R.string.action_select_url);
        menu.add(Menu.NONE, CONTEXT_MENU_SHARE_TRANSCRIPT_ID, Menu.NONE, R.string.action_share_transcript);
        if (!DataUtils.isNullOrEmpty(mTerminalView.getStoredSelectedText()))
            menu.add(Menu.NONE, CONTEXT_MENU_SHARE_SELECTED_TEXT, Menu.NONE, R.string.action_share_selected_text);
        if (autoFillEnabled)
            menu.add(Menu.NONE, CONTEXT_MENU_AUTOFILL_USERNAME, Menu.NONE, R.string.action_autofill_username);
        if (autoFillEnabled)
            menu.add(Menu.NONE, CONTEXT_MENU_AUTOFILL_PASSWORD, Menu.NONE, R.string.action_autofill_password);
        menu.add(Menu.NONE, CONTEXT_MENU_RESET_TERMINAL_ID, Menu.NONE, R.string.action_reset_terminal);
        menu.add(Menu.NONE, CONTEXT_MENU_KILL_PROCESS_ID, Menu.NONE, getResources().getString(R.string.action_kill_process, getCurrentSession().getPid())).setEnabled(currentSession.isRunning());
        menu.add(Menu.NONE, CONTEXT_MENU_STYLING_ID, Menu.NONE, R.string.action_style_terminal);
        menu.add(Menu.NONE, CONTEXT_MENU_TOGGLE_KEEP_SCREEN_ON, Menu.NONE, R.string.action_toggle_keep_screen_on).setCheckable(true).setChecked(mPreferences.shouldKeepScreenOn());
        menu.add(Menu.NONE, CONTEXT_MENU_HELP_ID, Menu.NONE, R.string.action_open_help);
        menu.add(Menu.NONE, CONTEXT_MENU_SETTINGS_ID, Menu.NONE, R.string.action_open_settings);
        menu.add(Menu.NONE, CONTEXT_MENU_REPORT_ID, Menu.NONE, R.string.action_report_issue);
    }

    /** Hook system menu to show context menu instead. */
    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        mTerminalView.showContextMenu();
        return false;
    }

    @Override
    public boolean onContextItemSelected(MenuItem item) {
        TerminalSession session = getCurrentSession();

        switch (item.getItemId()) {
            case CONTEXT_MENU_SELECT_URL_ID:
                mTermuxTerminalViewClient.showUrlSelection();
                return true;
            case CONTEXT_MENU_SHARE_TRANSCRIPT_ID:
                mTermuxTerminalViewClient.shareSessionTranscript();
                return true;
            case CONTEXT_MENU_SHARE_SELECTED_TEXT:
                mTermuxTerminalViewClient.shareSelectedText();
                return true;
            case CONTEXT_MENU_AUTOFILL_USERNAME:
                mTerminalView.requestAutoFillUsername();
                return true;
            case CONTEXT_MENU_AUTOFILL_PASSWORD:
                mTerminalView.requestAutoFillPassword();
                return true;
            case CONTEXT_MENU_RESET_TERMINAL_ID:
                onResetTerminalSession(session);
                return true;
            case CONTEXT_MENU_KILL_PROCESS_ID:
                showKillSessionDialog(session);
                return true;
            case CONTEXT_MENU_STYLING_ID:
                showStylingDialog();
                return true;
            case CONTEXT_MENU_TOGGLE_KEEP_SCREEN_ON:
                toggleKeepScreenOn();
                return true;
            case CONTEXT_MENU_HELP_ID:
                ActivityUtils.startActivity(this, new Intent(this, HelpActivity.class));
                return true;
            case CONTEXT_MENU_SETTINGS_ID:
                ActivityUtils.startActivity(this, new Intent(this, SettingsActivity.class));
                return true;
            case CONTEXT_MENU_REPORT_ID:
                mTermuxTerminalViewClient.reportIssueFromTranscript();
                return true;
            default:
                return super.onContextItemSelected(item);
        }
    }

    @Override
    public void onContextMenuClosed(Menu menu) {
        super.onContextMenuClosed(menu);
        // onContextMenuClosed() is triggered twice if back button is pressed to dismiss instead of tap for some reason
        mTerminalView.onContextMenuClosed(menu);
    }

    private void showKillSessionDialog(TerminalSession session) {
        if (session == null) return;

        final AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setIcon(android.R.drawable.ic_dialog_alert);
        b.setMessage(R.string.title_confirm_kill_process);
        b.setPositiveButton(android.R.string.yes, (dialog, id) -> {
            dialog.dismiss();
            session.finishIfRunning();
        });
        b.setNegativeButton(android.R.string.no, null);
        b.show();
    }

    private void onResetTerminalSession(TerminalSession session) {
        if (session != null) {
            session.reset();
            showToast(getResources().getString(R.string.msg_terminal_reset), true);

            if (mTermuxTerminalSessionActivityClient != null)
                mTermuxTerminalSessionActivityClient.onResetTerminalSession();
        }
    }

    private void showStylingDialog() {
        Intent stylingIntent = new Intent();
        stylingIntent.setClassName(TermuxConstants.TERMUX_STYLING_PACKAGE_NAME, TermuxConstants.TERMUX_STYLING_APP.TERMUX_STYLING_ACTIVITY_NAME);
        try {
            startActivity(stylingIntent);
        } catch (ActivityNotFoundException | IllegalArgumentException e) {
            // The startActivity() call is not documented to throw IllegalArgumentException.
            // However, crash reporting shows that it sometimes does, so catch it here.
            new AlertDialog.Builder(this).setMessage(getString(R.string.error_styling_not_installed))
                .setPositiveButton(R.string.action_styling_install,
                    (dialog, which) -> ActivityUtils.startActivity(this, new Intent(Intent.ACTION_VIEW, Uri.parse(TermuxConstants.TERMUX_STYLING_FDROID_PACKAGE_URL))))
                .setNegativeButton(android.R.string.cancel, null).show();
        }
    }
    private void toggleKeepScreenOn() {
        if (mTerminalView.getKeepScreenOn()) {
            mTerminalView.setKeepScreenOn(false);
            mPreferences.setKeepScreenOn(false);
        } else {
            mTerminalView.setKeepScreenOn(true);
            mPreferences.setKeepScreenOn(true);
        }
    }



    /**
     * For processes to access primary external storage (/sdcard, /storage/emulated/0, ~/storage/shared),
     * termux needs to be granted legacy WRITE_EXTERNAL_STORAGE or MANAGE_EXTERNAL_STORAGE permissions
     * if targeting targetSdkVersion 30 (android 11) and running on sdk 30 (android 11) and higher.
     */
    public void requestStoragePermission(boolean isPermissionCallback) {
        new Thread() {
            @Override
            public void run() {
                // Do not ask for permission again
                int requestCode = isPermissionCallback ? -1 : PermissionUtils.REQUEST_GRANT_STORAGE_PERMISSION;

                // If permission is granted, then also setup storage symlinks.
                if(PermissionUtils.checkAndRequestLegacyOrManageExternalStoragePermission(
                    TermuxActivity.this, requestCode, !isPermissionCallback)) {
                    if (isPermissionCallback)
                        Logger.logInfoAndShowToast(TermuxActivity.this, LOG_TAG,
                            getString(com.termux.shared.R.string.msg_storage_permission_granted_on_request));

                    TermuxInstaller.setupStorageSymlinks(TermuxActivity.this);
                } else {
                    if (isPermissionCallback)
                        Logger.logInfoAndShowToast(TermuxActivity.this, LOG_TAG,
                            getString(com.termux.shared.R.string.msg_storage_permission_not_granted_on_request));
                }
            }
        }.start();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        Logger.logVerbose(LOG_TAG, "onActivityResult: requestCode: " + requestCode + ", resultCode: "  + resultCode + ", data: "  + IntentUtils.getIntentString(data));
        if (requestCode == PermissionUtils.REQUEST_GRANT_STORAGE_PERMISSION) {
            requestStoragePermission(true);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        Logger.logVerbose(LOG_TAG, "onRequestPermissionsResult: requestCode: " + requestCode + ", permissions: "  + Arrays.toString(permissions) + ", grantResults: "  + Arrays.toString(grantResults));
        if (requestCode == PermissionUtils.REQUEST_GRANT_STORAGE_PERMISSION) {
            requestStoragePermission(true);
        }
    }



    public int getNavBarHeight() {
        return mNavBarHeight;
    }

    public TermuxActivityRootView getTermuxActivityRootView() {
        return mTermuxActivityRootView;
    }

    public View getTermuxActivityBottomSpaceView() {
        return mTermuxActivityBottomSpaceView;
    }

    public ExtraKeysView getExtraKeysView() {
        return mExtraKeysView;
    }

    public TermuxTerminalExtraKeys getTermuxTerminalExtraKeys() {
        return mTermuxTerminalExtraKeys;
    }

    public void setExtraKeysView(ExtraKeysView extraKeysView) {
        mExtraKeysView = extraKeysView;
    }

    public DrawerLayout getDrawer() {
        return (DrawerLayout) findViewById(R.id.drawer_layout);
    }


    public ViewPager getTerminalToolbarViewPager() {
        return (ViewPager) findViewById(R.id.terminal_toolbar_view_pager);
    }

    public float getTerminalToolbarDefaultHeight() {
        return mTerminalToolbarDefaultHeight;
    }

    public boolean isTerminalViewSelected() {
        return getTerminalToolbarViewPager().getCurrentItem() == 0;
    }

    public boolean isTerminalToolbarTextInputViewSelected() {
        return getTerminalToolbarViewPager().getCurrentItem() == 1;
    }


    public void termuxSessionListNotifyUpdated() {
        mTermuxSessionListViewController.notifyDataSetChanged();
    }

    public boolean isVisible() {
        return mIsVisible;
    }

    public boolean isOnResumeAfterOnCreate() {
        return mIsOnResumeAfterOnCreate;
    }

    public boolean isActivityRecreated() {
        return mIsActivityRecreated;
    }



    public TermuxService getTermuxService() {
        return mTermuxService;
    }

    public TerminalView getTerminalView() {
        return mTerminalView;
    }

    public TermuxTerminalViewClient getTermuxTerminalViewClient() {
        return mTermuxTerminalViewClient;
    }

    public TermuxTerminalSessionActivityClient getTermuxTerminalSessionClient() {
        return mTermuxTerminalSessionActivityClient;
    }

    @Nullable
    public TerminalSession getCurrentSession() {
        if (mTerminalView != null)
            return mTerminalView.getCurrentSession();
        else
            return null;
    }

    public TermuxAppSharedPreferences getPreferences() {
        return mPreferences;
    }

    public TermuxAppSharedProperties getProperties() {
        return mProperties;
    }




    public static void updateTermuxActivityStyling(Context context, boolean recreateActivity) {
        // Make sure that terminal styling is always applied.
        Intent stylingIntent = new Intent(TERMUX_ACTIVITY.ACTION_RELOAD_STYLE);
        stylingIntent.putExtra(TERMUX_ACTIVITY.EXTRA_RECREATE_ACTIVITY, recreateActivity);
        context.sendBroadcast(stylingIntent);
    }

    private void registerTermuxActivityBroadcastReceiver() {
        IntentFilter intentFilter = new IntentFilter();
        intentFilter.addAction(TERMUX_ACTIVITY.ACTION_NOTIFY_APP_CRASH);
        intentFilter.addAction(TERMUX_ACTIVITY.ACTION_RELOAD_STYLE);
        intentFilter.addAction(TERMUX_ACTIVITY.ACTION_REQUEST_PERMISSIONS);

        registerReceiver(mTermuxActivityBroadcastReceiver, intentFilter);
    }

    private void unregisterTermuxActivityBroadcastReceiver() {
        unregisterReceiver(mTermuxActivityBroadcastReceiver);
    }

    private void fixTermuxActivityBroadcastReceiverIntent(Intent intent) {
        if (intent == null) return;

        String extraReloadStyle = intent.getStringExtra(TERMUX_ACTIVITY.EXTRA_RELOAD_STYLE);
        if ("storage".equals(extraReloadStyle)) {
            intent.removeExtra(TERMUX_ACTIVITY.EXTRA_RELOAD_STYLE);
            intent.setAction(TERMUX_ACTIVITY.ACTION_REQUEST_PERMISSIONS);
        }
    }

    class TermuxActivityBroadcastReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;

            if (mIsVisible) {
                fixTermuxActivityBroadcastReceiverIntent(intent);

                switch (intent.getAction()) {
                    case TERMUX_ACTIVITY.ACTION_NOTIFY_APP_CRASH:
                        Logger.logDebug(LOG_TAG, "Received intent to notify app crash");
                        TermuxCrashUtils.notifyAppCrashFromCrashLogFile(context, LOG_TAG);
                        return;
                    case TERMUX_ACTIVITY.ACTION_RELOAD_STYLE:
                        Logger.logDebug(LOG_TAG, "Received intent to reload styling");
                        reloadActivityStyling(intent.getBooleanExtra(TERMUX_ACTIVITY.EXTRA_RECREATE_ACTIVITY, true));
                        return;
                    case TERMUX_ACTIVITY.ACTION_REQUEST_PERMISSIONS:
                        Logger.logDebug(LOG_TAG, "Received intent to request storage permissions");
                        requestStoragePermission(false);
                        return;
                    default:
                }
            }
        }
    }

    private void reloadActivityStyling(boolean recreateActivity) {
        if (mProperties != null) {
            reloadProperties();

            if (mExtraKeysView != null) {
                mExtraKeysView.setButtonTextAllCaps(mProperties.shouldExtraKeysTextBeAllCaps());
                mExtraKeysView.reload(mTermuxTerminalExtraKeys.getExtraKeysInfo(), mTerminalToolbarDefaultHeight);
            }

            // Update NightMode.APP_NIGHT_MODE
            TermuxThemeUtils.setAppNightMode(mProperties.getNightMode());
        }

        setMargins();
        setTerminalToolbarHeight();

        FileReceiverActivity.updateFileReceiverActivityComponentsState(this);

        if (mTermuxTerminalSessionActivityClient != null)
            mTermuxTerminalSessionActivityClient.onReloadActivityStyling();

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onReloadActivityStyling();

        applyTermux2TerminalStyling();

        // To change the activity and drawer theme, activity needs to be recreated.
        // It will destroy the activity, including all stored variables and views, and onCreate()
        // will be called again. Extra keys input text, terminal sessions and transcripts will be preserved.
        if (recreateActivity) {
            Logger.logDebug(LOG_TAG, "Recreating activity");
            TermuxActivity.this.recreate();
        }
    }



    public static void startTermuxActivity(@NonNull final Context context) {
        ActivityUtils.startActivity(context, newInstance(context));
    }

    public static Intent newInstance(@NonNull final Context context) {
        Intent intent = new Intent(context, TermuxActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }

}
