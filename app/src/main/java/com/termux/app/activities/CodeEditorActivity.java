package com.termux.app.activities;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.termux.R;
import com.termux.shared.termux.TermuxConstants;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Termux 2 built-in clean, notes-like monochrome code editor.
 * Invoked via `nano <file>` (shell wrapper) or directly from the .bashrc drawer panel.
 */
public final class CodeEditorActivity extends AppCompatActivity {

    public static final String EXTRA_FILE_PATH = "file_path";
    private static final int MAX_FILE_BYTES = 2 * 1024 * 1024; // 2 MB safe cap
    private static final int MAX_UNDO_STEPS = 40;

    private final ExecutorService mIoExecutor = Executors.newSingleThreadExecutor();
    private final Deque<String> mUndoStack = new ArrayDeque<>();
    private final List<Integer> mMatchOffsets = new ArrayList<>();

    private File mTargetFile;
    private String mOriginalText = "";
    private boolean mIsDirty = false;
    private boolean mSuppressWatcher = false;
    private int mCurrentMatchIndex = -1;

    private TextView mTitleView;
    private TextView mSubtitleView;
    private TextView mStatusView;
    private EditText mEditor;
    private ScrollView mScrollView;
    private MaterialButton mSaveButton;
    private View mFindBar;
    private View mFindDivider;
    private EditText mFindInput;
    private TextView mFindCount;

    public static Intent newIntent(@NonNull Context context, @NonNull String filePath) {
        Intent intent = new Intent(context, CodeEditorActivity.class);
        intent.putExtra(EXTRA_FILE_PATH, filePath);
        return intent;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_code_editor);

        mTitleView = findViewById(R.id.editor_title);
        mSubtitleView = findViewById(R.id.editor_subtitle);
        mStatusView = findViewById(R.id.editor_status_text);
        mEditor = findViewById(R.id.editor_edit_text);
        mScrollView = findViewById(R.id.editor_scroll_view);
        mSaveButton = findViewById(R.id.editor_btn_save);
        mFindBar = findViewById(R.id.editor_find_bar);
        mFindDivider = findViewById(R.id.editor_find_divider);
        mFindInput = findViewById(R.id.editor_find_input);
        mFindCount = findViewById(R.id.editor_find_count);

        mTargetFile = resolveTargetFile(getIntent());
        updateHeader();

        findViewById(R.id.editor_btn_back).setOnClickListener(v -> handleExitRequest());
        findViewById(R.id.editor_btn_find).setOnClickListener(v -> toggleFindBar());
        findViewById(R.id.editor_btn_undo).setOnClickListener(v -> performUndo());
        mSaveButton.setOnClickListener(v -> saveFileAsync(false));

        findViewById(R.id.editor_btn_tab).setOnClickListener(v -> insertAtCursor("  "));
        findViewById(R.id.editor_btn_top).setOnClickListener(v -> {
            mEditor.setSelection(0);
            mScrollView.smoothScrollTo(0, 0);
            updateStatusBar();
        });
        findViewById(R.id.editor_btn_bottom).setOnClickListener(v -> {
            int len = mEditor.getText() != null ? mEditor.getText().length() : 0;
            mEditor.setSelection(len);
            mScrollView.post(() -> mScrollView.fullScroll(View.FOCUS_DOWN));
            updateStatusBar();
        });

        setupFindBar();
        setupEditorWatchers();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                handleExitRequest();
            }
        });

        loadFileAsync();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        File next = resolveTargetFile(intent);
        if (!next.equals(mTargetFile)) {
            mTargetFile = next;
            mUndoStack.clear();
            updateHeader();
            loadFileAsync();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mIoExecutor.shutdownNow();
    }

    private File resolveTargetFile(@Nullable Intent intent) {
        String path = null;
        if (intent != null) {
            path = intent.getStringExtra(EXTRA_FILE_PATH);
            if ((path == null || path.trim().isEmpty()) && intent.getData() != null) {
                Uri uri = intent.getData();
                if ("file".equals(uri.getScheme())) {
                    path = uri.getPath();
                }
            }
        }
        if (path == null || path.trim().isEmpty()) {
            return new File(TermuxConstants.TERMUX_HOME_DIR_PATH, "untitled.txt");
        }
        path = path.trim();
        if (path.startsWith("~/")) {
            path = TermuxConstants.TERMUX_HOME_DIR_PATH + path.substring(1);
        } else if (path.equals("~")) {
            path = TermuxConstants.TERMUX_HOME_DIR_PATH;
        }
        return new File(path);
    }

    private void updateHeader() {
        String name = mTargetFile != null ? mTargetFile.getName() : "untitled";
        mTitleView.setText(mIsDirty ? (name + " •") : name);

        String fullPath = mTargetFile != null ? mTargetFile.getAbsolutePath() : "";
        if (fullPath.startsWith(TermuxConstants.TERMUX_HOME_DIR_PATH)) {
            fullPath = "~" + fullPath.substring(TermuxConstants.TERMUX_HOME_DIR_PATH.length());
        }
        mSubtitleView.setText(fullPath);
        mSaveButton.setAlpha(mIsDirty ? 1.0f : 0.72f);
    }

    private void setupEditorWatchers() {
        mEditor.addTextChangedListener(new TextWatcher() {
            private String beforeSnapshot;

            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                if (!mSuppressWatcher) {
                    beforeSnapshot = s.toString();
                }
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                // Auto-indent when user presses Enter
                if (!mSuppressWatcher && count == 1 && start < s.length() && s.charAt(start) == '\n') {
                    String indent = extractLineIndent(s, start);
                    if (!indent.isEmpty()) {
                        mEditor.post(() -> insertAtCursor(indent));
                    }
                }
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (mSuppressWatcher) return;
                if (beforeSnapshot != null && !beforeSnapshot.equals(s.toString())) {
                    if (mUndoStack.size() >= MAX_UNDO_STEPS) {
                        mUndoStack.removeFirst();
                    }
                    mUndoStack.addLast(beforeSnapshot);
                }
                boolean nowDirty = !s.toString().equals(mOriginalText);
                if (nowDirty != mIsDirty) {
                    mIsDirty = nowDirty;
                    updateHeader();
                }
                updateStatusBar();
                if (mFindBar.getVisibility() == View.VISIBLE) {
                    recomputeFindMatches(false);
                }
            }
        });

        mEditor.setOnClickListener(v -> updateStatusBar());
        mEditor.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (event.isCtrlPressed() && keyCode == KeyEvent.KEYCODE_S) {
                    saveFileAsync(false);
                    return true;
                }
                if (event.isCtrlPressed() && keyCode == KeyEvent.KEYCODE_F) {
                    toggleFindBar();
                    return true;
                }
                if (event.isCtrlPressed() && keyCode == KeyEvent.KEYCODE_Z) {
                    performUndo();
                    return true;
                }
            }
            mEditor.post(this::updateStatusBar);
            return false;
        });
    }

    private String extractLineIndent(@NonNull CharSequence text, int newlinePos) {
        int lineStart = newlinePos - 1;
        while (lineStart >= 0 && text.charAt(lineStart) != '\n') {
            lineStart--;
        }
        lineStart++;
        StringBuilder sb = new StringBuilder();
        for (int i = lineStart; i < newlinePos; i++) {
            char c = text.charAt(i);
            if (c == ' ' || c == '\t') {
                sb.append(c);
            } else {
                break;
            }
        }
        return sb.toString();
    }

    private void insertAtCursor(@NonNull String snippet) {
        Editable editable = mEditor.getText();
        if (editable == null) return;
        int start = Math.max(0, mEditor.getSelectionStart());
        int end = Math.max(0, mEditor.getSelectionEnd());
        editable.replace(Math.min(start, end), Math.max(start, end), snippet);
    }

    private void performUndo() {
        if (mUndoStack.isEmpty()) {
            Toast.makeText(this, "Nothing to undo", Toast.LENGTH_SHORT).show();
            return;
        }
        String prev = mUndoStack.removeLast();
        int cursor = Math.min(Math.max(0, mEditor.getSelectionStart()), prev.length());
        mSuppressWatcher = true;
        mEditor.setText(prev);
        mEditor.setSelection(cursor);
        mSuppressWatcher = false;
        mIsDirty = !prev.equals(mOriginalText);
        updateHeader();
        updateStatusBar();
    }

    private void setupFindBar() {
        findViewById(R.id.editor_find_close).setOnClickListener(v -> toggleFindBar());
        findViewById(R.id.editor_find_next).setOnClickListener(v -> jumpToMatch(1));
        findViewById(R.id.editor_find_prev).setOnClickListener(v -> jumpToMatch(-1));

        mFindInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                recomputeFindMatches(true);
            }
        });

        mFindInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                jumpToMatch(1);
                return true;
            }
            return false;
        });
    }

    private void toggleFindBar() {
        boolean show = mFindBar.getVisibility() != View.VISIBLE;
        mFindBar.setVisibility(show ? View.VISIBLE : View.GONE);
        mFindDivider.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            mFindInput.requestFocus();
            recomputeFindMatches(false);
        } else {
            mEditor.requestFocus();
        }
    }

    private void recomputeFindMatches(boolean jumpFirst) {
        mMatchOffsets.clear();
        mCurrentMatchIndex = -1;
        String query = mFindInput.getText() != null ? mFindInput.getText().toString() : "";
        String content = mEditor.getText() != null ? mEditor.getText().toString() : "";

        if (!query.isEmpty() && !content.isEmpty()) {
            String lowerContent = content.toLowerCase(Locale.ROOT);
            String lowerQuery = query.toLowerCase(Locale.ROOT);
            int idx = lowerContent.indexOf(lowerQuery);
            while (idx >= 0) {
                mMatchOffsets.add(idx);
                idx = lowerContent.indexOf(lowerQuery, idx + lowerQuery.length());
            }
        }

        if (mMatchOffsets.isEmpty()) {
            mFindCount.setText("0/0");
            return;
        }
        if (jumpFirst) {
            mCurrentMatchIndex = 0;
            selectMatch(mCurrentMatchIndex, query.length());
        } else {
            mFindCount.setText(String.format(Locale.US, "0/%d", mMatchOffsets.size()));
        }
    }

    private void jumpToMatch(int delta) {
        if (mMatchOffsets.isEmpty()) {
            recomputeFindMatches(true);
            return;
        }
        String query = mFindInput.getText() != null ? mFindInput.getText().toString() : "";
        if (query.isEmpty()) return;
        if (mCurrentMatchIndex < 0) {
            mCurrentMatchIndex = 0;
        } else {
            mCurrentMatchIndex = (mCurrentMatchIndex + delta + mMatchOffsets.size()) % mMatchOffsets.size();
        }
        selectMatch(mCurrentMatchIndex, query.length());
    }

    private void selectMatch(int index, int queryLen) {
        int start = mMatchOffsets.get(index);
        int textLen = mEditor.getText() != null ? mEditor.getText().length() : 0;
        int end = Math.min(start + queryLen, textLen);
        mEditor.requestFocus();
        mEditor.setSelection(start, end);
        mFindCount.setText(String.format(Locale.US, "%d/%d", index + 1, mMatchOffsets.size()));
        updateStatusBar();
    }

    private void updateStatusBar() {
        CharSequence text = mEditor.getText();
        if (text == null) return;
        int pos = Math.max(0, Math.min(mEditor.getSelectionStart(), text.length()));
        int line = 1;
        int col = 1;
        int totalLines = 1;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n') {
                totalLines++;
                if (i < pos) {
                    line++;
                    col = 1;
                }
            } else if (i < pos) {
                col++;
            }
        }
        mStatusView.setText(String.format(Locale.US, "Ln %d, Col %d · %d lines", line, col, totalLines));
    }

    private void loadFileAsync() {
        final File file = mTargetFile;
        mStatusView.setText("Loading...");
        mIoExecutor.execute(() -> {
            String loaded = "";
            String error = null;
            boolean isNewFile = false;
            try {
                if (!file.exists()) {
                    isNewFile = true;
                } else if (file.isDirectory()) {
                    error = "Path is a directory";
                } else if (file.length() > MAX_FILE_BYTES) {
                    error = "File larger than 2 MB (use nano --real)";
                } else {
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    try (FileInputStream fis = new FileInputStream(file)) {
                        int n;
                        while ((n = fis.read(buf)) >= 0) {
                            baos.write(buf, 0, n);
                        }
                    }
                    loaded = baos.toString("UTF-8");
                }
            } catch (Exception e) {
                error = e.getMessage();
            }

            final String finalLoaded = loaded;
            final String finalError = error;
            final boolean finalIsNew = isNewFile;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (finalError != null) {
                    Toast.makeText(this, finalError, Toast.LENGTH_LONG).show();
                    mStatusView.setText(finalError);
                    return;
                }
                mOriginalText = finalLoaded;
                mIsDirty = false;
                mSuppressWatcher = true;
                mEditor.setText(finalLoaded);
                mEditor.setSelection(0);
                mSuppressWatcher = false;
                updateHeader();
                updateStatusBar();
                if (finalIsNew) {
                    mStatusView.setText("New file · Ln 1, Col 1");
                }
            });
        });
    }

    private void saveFileAsync(boolean finishAfterSave) {
        final File file = mTargetFile;
        final String content = mEditor.getText() != null ? mEditor.getText().toString() : "";
        final byte[] bytes = content.getBytes(StandardCharsets.UTF_8);

        mIoExecutor.execute(() -> {
            String error = null;
            try {
                File parent = file.getParentFile();
                if (parent != null && !parent.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    parent.mkdirs();
                }
                File tmp = parent != null ? new File(parent, "." + file.getName() + ".t2tmp") : null;
                boolean written = false;
                if (tmp != null) {
                    try {
                        try (FileOutputStream fos = new FileOutputStream(tmp, false)) {
                            fos.write(bytes);
                            fos.getFD().sync();
                        }
                        if (tmp.renameTo(file)) {
                            written = true;
                        } else {
                            //noinspection ResultOfMethodCallIgnored
                            tmp.delete();
                        }
                    } catch (Exception ignored) {
                        // Fall back to direct write below
                    }
                }
                if (!written) {
                    try (FileOutputStream fos = new FileOutputStream(file, false)) {
                        fos.write(bytes);
                        fos.getFD().sync();
                    }
                }
            } catch (Exception e) {
                error = e.getMessage();
            }

            final String finalError = error;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (finalError != null) {
                    Toast.makeText(this, "Save failed: " + finalError, Toast.LENGTH_LONG).show();
                    return;
                }
                mOriginalText = content;
                mIsDirty = false;
                updateHeader();
                Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
                if (finishAfterSave) {
                    finish();
                }
            });
        });
    }

    private void handleExitRequest() {
        if (!mIsDirty) {
            finish();
            return;
        }
        try {
            new AlertDialog.Builder(this)
                .setTitle("Unsaved changes")
                .setMessage("Save changes to " + (mTargetFile != null ? mTargetFile.getName() : "file") + "?")
                .setPositiveButton("Save", (d, w) -> saveFileAsync(true))
                .setNegativeButton("Discard", (d, w) -> finish())
                .setNeutralButton("Cancel", null)
                .show();
        } catch (Throwable ignored) {
            finish();
        }
    }
}
