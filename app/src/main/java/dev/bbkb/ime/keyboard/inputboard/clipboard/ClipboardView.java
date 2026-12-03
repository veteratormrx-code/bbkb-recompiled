package dev.bbkb.ime.keyboard.inputboard.clipboard;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.RelativeLayout;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.ImageButton;
import android.widget.PopupMenu;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import dev.bbkb.ime.R;
import dev.bbkb.ime.core.AudioAndHapticFeedbackManager;
import dev.bbkb.ime.keyboard.KeyboardColorManager;
import dev.bbkb.ime.keyboard.KeyboardSwitcher;

import java.util.HashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import dev.bbkb.ime.keyboard.inputboard.BoardHeightPolicy;
import dev.bbkb.ime.keyboard.inputboard.BoardQueryInput;
import kotlin.Unit;


public class ClipboardView extends RelativeLayout implements ClipboardHistoryManager.OnHistoryChangedListener, ClipboardActionCallback {

    private OnPasteListener keyboardDelegate;

    private final RecyclerView recyclerView;

    private ClipboardHistoryManager clipboardHistoryManager;

    private boolean isOpening;

    private final Context context;

    private final KeyboardSwitcher keyboardSwitcher;

    private final int clipboardMaxSize;

    private final View emptyStateView;

    private ClipboardAdapter adapter;
    private BoardQueryInput searchInput;
    private View editingBar;
    private TextView filterButton;
    private TextView sequenceButton;
    private TextView nextAction;
    private TextView nextPreview;
    private LinearLayout nextPanel;
    private ClipboardPasteSequence sequence;
    private TextView noMatchesView;
    private String query = "";
    private Filter filter = Filter.ALL;
    private long revealClipId;
    private boolean scrollToTopOnOpen;

    enum Filter {
        ALL(R.string.clipboard_filter_all), TEXT(R.string.clipboard_filter_text),
        LINK(R.string.clipboard_filter_links), IMAGE(R.string.clipboard_filter_images);

        final int label;

        Filter(int label) {
            this.label = label;
        }
    }


    public interface OnPasteListener {
        /** Insert {@code text} into the focused field. */
        boolean onPaste(CharSequence text);

        default boolean onPasteEntry(ClipEntry entry) {
            return onPaste(entry.getText());
        }

        default boolean canStartSequence() {
            return true;
        }
    }

    public ClipboardView(Context context, AttributeSet attributeSet) {
        this(context, attributeSet, 0);
    }

    /** @param defStyleAttr the default style attribute */
    public ClipboardView(Context context, AttributeSet attributeSet, int defStyleAttr) {
        super(context, attributeSet, defStyleAttr);
        // Assigned here so every constructor path sets it.
        this.context = context;
        LayoutInflater.from(context).inflate(R.layout.clipboard, this);
        this.recyclerView = (RecyclerView) findViewById(R.id.clipboardView);
        this.recyclerView.setLayoutManager(new LinearLayoutManager(context));
        this.emptyStateView = findViewById(R.id.empty_clipboard);
        
        hide();
        this.keyboardSwitcher = KeyboardSwitcher.getInstance();
        this.clipboardMaxSize = BoardHeightPolicy.fallbackHeight(getContext().getResources());

        if (KeyboardColorManager.INSTANCE.isInitialized()) {
            boolean modernBoards = KeyboardColorManager.styleSpec().getModernBoards();
            setBackgroundColor(modernBoards
                    ? KeyboardColorManager.INSTANCE.getBackgroundColor()
                    : KeyboardColorManager.INSTANCE.getKeyColor());
            if (modernBoards) {
                final float density = getResources().getDisplayMetrics().density;
                final int marginH = (int) (8 * density);
                final int marginV = (int) (3 * density);
                this.recyclerView.addItemDecoration(new RecyclerView.ItemDecoration() {
                    @Override
                    public void getItemOffsets(android.graphics.Rect outRect, View view,
                            RecyclerView parent, RecyclerView.State state) {
                        outRect.set(marginH, marginV, marginH, marginV);
                    }
                });
            }

            android.view.View emptyClipboardView = findViewById(R.id.empty_clipboard);
            if (emptyClipboardView instanceof android.view.ViewGroup) {
                android.widget.ImageView emptyIcon = emptyClipboardView.findViewById(R.id.empty_clipboard_graphic);
                if (emptyIcon != null) {
                    KeyboardColorManager.INSTANCE.tint(
                        emptyIcon,
                        KeyboardColorManager.INSTANCE.getIconColorAlt()
                    );
                }

                android.view.ViewGroup emptyGroup = (android.view.ViewGroup) emptyClipboardView;
                int textColor = KeyboardColorManager.INSTANCE.getTextColor();
                for (int childIndex = 0; childIndex < emptyGroup.getChildCount(); childIndex++) {
                    android.view.View child = emptyGroup.getChildAt(childIndex);
                    if (child instanceof android.widget.TextView) {
                        ((android.widget.TextView) child).setTextColor(textColor);
                    }
                }

                if (modernBoards && emptyIcon != null) {
                    applyMaterialEmptyState(emptyGroup, emptyIcon);
                }
            }
        }
    }

    /** Modern empty state: a small icon in a tonal circle, the two text lines restacked beneath it. */
    private void applyMaterialEmptyState(android.view.ViewGroup emptyGroup,
            android.widget.ImageView emptyIcon) {
        final float density = getResources().getDisplayMetrics().density;
        int chipSize = (int) (112 * density);
        android.widget.FrameLayout.LayoutParams chipParams =
                new android.widget.FrameLayout.LayoutParams(
                        chipSize, chipSize, android.view.Gravity.CENTER);
        emptyIcon.setLayoutParams(chipParams);
        emptyIcon.setTranslationY(-44 * density);
        int pad = (int) (26 * density);
        emptyIcon.setPadding(pad, pad, pad, pad);
        // The legacy illustration is an ultra-wide 1342x755 canvas whose glyph shrinks to nothing
        // in the chip, so use the same glyph on a square canvas (the tint list carries over).
        emptyIcon.setImageResource(R.drawable.ic_inputboard_clipboard_empty_glyph);
        android.graphics.drawable.GradientDrawable circle =
                new android.graphics.drawable.GradientDrawable();
        circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        circle.setColor(KeyboardColorManager.INSTANCE.getKeyColorAlt());
        emptyIcon.setBackground(circle);

        java.util.List<android.widget.TextView> texts = new java.util.ArrayList<>();
        for (int i = 0; i < emptyGroup.getChildCount(); i++) {
            android.view.View child = emptyGroup.getChildAt(i);
            if (child instanceof android.widget.TextView) {
                texts.add((android.widget.TextView) child);
            }
        }
        // XML order: [0] = user hint (bottom line), [1] = headline.
        if (texts.size() >= 2) {
            android.widget.TextView headline = texts.get(1);
            android.widget.TextView hint = texts.get(0);
            styleMaterialEmptyText(headline, 34 * density, 16,
                    KeyboardColorManager.INSTANCE.getTextColor(), true);
            styleMaterialEmptyText(hint, 66 * density, 14,
                    KeyboardColorManager.INSTANCE.getHintColor(KeyboardColorManager.ALPHA_FULL), false);
        }
    }

    private void styleMaterialEmptyText(android.widget.TextView textView,
            float translationY, int textSizeSp, int color, boolean medium) {
        textView.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.CENTER));
        textView.setTranslationY(translationY);
        textView.setGravity(android.view.Gravity.CENTER);
        textView.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, textSizeSp);
        textView.setTextColor(color);
        if (medium) {
            textView.setTypeface(dev.bbkb.ime.keyboard.KeyboardView
                    .mediumWeightTypeface(textView.getTypeface()));
        }
    }

    public boolean isVisible() {
        return getVisibility() == View.VISIBLE;
    }

    public boolean isOpening() {
        return this.isOpening;
    }

    /** @param opening true while the board is being opened */
    public void setOpening(boolean opening) {
        this.isOpening = opening;
    }

    /** Open the board and reconcile the system clipboard after loading the history. */
    public void show() {
        setVisibility(View.VISIBLE);
        if (this.adapter != null && this.clipboardHistoryManager != null) {
            this.adapter.onBoardShown(ClipboardPrefs.isLinkPreviewsEnabled(this.context));
            long recoveredClip = this.clipboardHistoryManager.refreshForBoard();
            if (recoveredClip != 0) revealClipId = recoveredClip;
        }
        scrollToTopOnOpen = true;
        updateFilteredRows();
    }

    public void hide() {
        setVisibility(View.GONE);
        closeSearch();
        if (editingBar != null) editingBar.setVisibility(GONE);
    }

    public void setListener(OnPasteListener listener) {
        this.keyboardDelegate = listener;
    }

    /**
     * @param widthMeasureSpec the width measure spec
     * @param heightMeasureSpec the height measure spec
     */
    @Override
    public void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = BoardHeightPolicy.measuredWidth(this);
        int height = BoardHeightPolicy.measuredHeight(this, keyboardSwitcher, clipboardMaxSize);
        Configuration configuration = getResources().getConfiguration();
        if (configuration.orientation == Configuration.ORIENTATION_PORTRAIT) {
            height = Math.max(height, Math.min(dp(configuration.screenHeightDp) * 46 / 100,
                    height + dp(220)));
        }
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
    }

    @Override
    public void onHistoryChanged() {
        if (this.adapter == null || this.clipboardHistoryManager == null) {
            return;
        }
        List<ClipEntry> pinned = this.clipboardHistoryManager.getPinned();
        List<ClipEntry> recent = this.clipboardHistoryManager.getRecent();
        Set<Long> ids = new HashSet<>();
        for (ClipEntry entry : pinned) ids.add(entry.getId());
        for (ClipEntry entry : recent) ids.add(entry.getId());
        this.adapter.getImageProvider().retainOnly(ids);
        updateFilteredRows();
    }

    private void updateFilteredRows() {
        if (adapter == null || clipboardHistoryManager == null) return;
        List<ClipboardItem> items = ClipboardItem.build(
                filtered(clipboardHistoryManager.getPinned()), filtered(clipboardHistoryManager.getRecent()));
        adapter.submitList(items, this::revealHistoryPosition);
        refreshSequence();
        if (noMatchesView != null) {
            boolean noMatches = items.isEmpty() && !clipboardHistoryManager.getHistory().isEmpty();
            noMatchesView.setVisibility(noMatches ? View.VISIBLE : View.GONE);
        }
        updateEmptyState();
    }

    private void revealHistoryPosition() {
        int position = scrollToTopOnOpen ? 0 : RecyclerView.NO_POSITION;
        scrollToTopOnOpen = false;
        if (revealClipId != 0) {
            List<ClipboardItem> items = adapter.getCurrentList();
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).getStableId() == revealClipId) {
                    position = i;
                    break;
                }
            }
            revealClipId = 0;
        }
        if (position != RecyclerView.NO_POSITION) {
            // Stable IDs can leave a newly inserted or promoted row above the viewport.
            ((LinearLayoutManager) recyclerView.getLayoutManager()).scrollToPositionWithOffset(position, 0);
        }
    }

    private List<ClipEntry> filtered(List<ClipEntry> entries) {
        if (filter == Filter.ALL && query.isEmpty()) return entries;
        List<ClipEntry> matching = new ArrayList<>();
        for (ClipEntry entry : entries) {
            if (matches(entry, query, filter, clipboardHistoryManager.isPasswordKeeperEntry(entry))) {
                matching.add(entry);
            }
        }
        return matching;
    }

    static boolean matches(ClipEntry entry, String query, Filter filter, boolean sensitive) {
        if (sensitive) return false;
        boolean image = entry.isImage();
        if (filter == Filter.IMAGE && !image) return false;
        if (filter == Filter.TEXT || filter == Filter.LINK) {
            if (image) return false;
            boolean link = android.util.Patterns.WEB_URL.matcher(entry.getText()).find();
            if (link != (filter == Filter.LINK)) return false;
        }
        String content = image ? entry.getLabel() : entry.getText();
        if (query.isEmpty()) return true;
        if (content == null) return false;
        for (int i = 0, end = content.length() - query.length(); i <= end; i++) {
            if (content.regionMatches(true, i, query, 0, query.length())) return true;
        }
        return false;
    }

    void initialize(ClipboardHistoryManager historyManager, ClipboardPasteSequence sequence,
            Context editorContext) {
        this.clipboardHistoryManager = historyManager;
        this.sequence = sequence;
        this.adapter = new ClipboardAdapter(context, ClipboardWebImageProvider.create(context));
        this.adapter.setActionCallback(this);
        this.recyclerView.setAdapter(this.adapter);
        this.clipboardHistoryManager.addHistoryChangedListener(this);
        editingBar = TextEditingBar.create(context, editorContext);
        attachControls();
        onHistoryChanged();
    }

    private void attachControls() {
        RelativeLayout parent = (RelativeLayout) recyclerView.getParent();
        LinearLayout controls = new LinearLayout(context);
        controls.setId(View.generateViewId());
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setBackgroundColor(KeyboardColorManager.INSTANCE.getKeyColor());

        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPaddingRelative(dp(12), 0, dp(2), 0);
        TextView title = controlText(16, true);
        title.setText(R.string.clipboard_board_title);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1f));

        sequenceButton = textAction(R.string.clipboard_sequence, view -> toggleSequence());
        header.addView(sequenceButton, new LinearLayout.LayoutParams(WRAP_CONTENT, dp(48)));

        filterButton = textAction(R.string.clipboard_filter_short, this::showFilters);
        filterButton.setContentDescription(getResources().getString(R.string.clipboard_filter_active,
                getResources().getString(filter.label)));
        header.addView(filterButton, new LinearLayout.LayoutParams(WRAP_CONTENT, dp(48)));
        header.addView(iconAction(R.drawable.ic_key_search, R.string.clipboard_search,
                view -> toggleSearch()), new LinearLayout.LayoutParams(dp(48), dp(48)));
        header.addView(iconAction(R.drawable.ic_inputboard_clipboard_more,
                R.string.clipboard_more_options, this::showOptions),
                new LinearLayout.LayoutParams(dp(48), dp(48)));
        controls.addView(header);

        searchInput = new BoardQueryInput(context, context.getString(R.string.clipboard_search), value -> {
            query = value.trim().toLowerCase(Locale.ROOT);
            updateFilteredRows();
            recyclerView.scrollToPosition(0);
            return Unit.INSTANCE;
        });
        searchInput.setVisibility(GONE);
        controls.addView(searchInput);
        editingBar.setVisibility(GONE);
        controls.addView(editingBar, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        nextPanel = new LinearLayout(context);
        nextPanel.setOrientation(LinearLayout.VERTICAL);
        nextPanel.setPaddingRelative(dp(12), dp(3), dp(12), dp(4));
        KeyboardColorManager colors = KeyboardColorManager.INSTANCE;
        nextPanel.setBackgroundColor(androidx.core.graphics.ColorUtils.blendARGB(
                colors.getKeyColor(), colors.getAccentColor(), 0.14f));
        nextAction = textAction(R.string.clipboard_sequence_next, view -> {
            if (keyboardDelegate == null || !keyboardDelegate.canStartSequence()) return;
            ClipEntry next = nextEntry();
            if (next != null) {
                onPasteClip(next);
            } else {
                startSequence();
            }
        });
        nextAction.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        nextAction.setTextColor(KeyboardColorManager.INSTANCE.getAccentColor());
        nextPreview = controlText(14, false);
        nextPreview.setPaddingRelative(dp(8), 0, dp(8), dp(4));
        nextPreview.setSingleLine(true);
        nextPreview.setEllipsize(TextUtils.TruncateAt.END);
        nextPanel.addView(nextAction, new LinearLayout.LayoutParams(MATCH_PARENT, dp(48)));
        nextPanel.addView(nextPreview, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        nextPanel.setVisibility(GONE);
        controls.addView(nextPanel);

        RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        params.addRule(ALIGN_PARENT_TOP);
        parent.addView(controls, params);
        ((RelativeLayout.LayoutParams) recyclerView.getLayoutParams()).addRule(BELOW, controls.getId());
        ((RelativeLayout.LayoutParams) emptyStateView.getLayoutParams()).addRule(BELOW, controls.getId());
        noMatchesView = controlText(15, false);
        noMatchesView.setText(R.string.clipboard_search_empty);
        noMatchesView.setGravity(Gravity.CENTER);
        noMatchesView.setVisibility(GONE);
        RelativeLayout.LayoutParams emptyParams = new RelativeLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT);
        emptyParams.addRule(BELOW, controls.getId());
        parent.addView(noMatchesView, emptyParams);
    }

    private TextView controlText(int size, boolean medium) {
        TextView text = new TextView(context);
        text.setTextColor(KeyboardColorManager.INSTANCE.getTextColor());
        text.setTextSize(size);
        text.setGravity(Gravity.CENTER_VERTICAL);
        if (medium) {
            text.setTypeface(dev.bbkb.ime.keyboard.KeyboardView.mediumWeightTypeface(text.getTypeface()));
        }
        return text;
    }

    private TextView textAction(int label, View.OnClickListener action) {
        TextView button = controlText(13, true);
        button.setGravity(Gravity.CENTER);
        button.setText(label);
        button.setMinWidth(dp(48));
        button.setPaddingRelative(dp(8), 0, dp(8), 0);
        button.setSingleLine(true);
        setAction(button, action);
        return button;
    }

    private ImageButton iconAction(int icon, int label, View.OnClickListener action) {
        ImageButton button = new ImageButton(context);
        button.setImageResource(icon);
        button.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
        button.setPadding(dp(13), dp(13), dp(13), dp(13));
        button.setImageTintList(ColorStateList.valueOf(KeyboardColorManager.INSTANCE.getTextColor()));
        button.setContentDescription(getResources().getText(label));
        setAction(button, action);
        return button;
    }

    private void setAction(View button, View.OnClickListener action) {
        int textColor = KeyboardColorManager.INSTANCE.getTextColor();
        button.setBackground(new RippleDrawable(
                ColorStateList.valueOf((textColor & 0x00ffffff) | 0x26000000),
                null, new android.graphics.drawable.ColorDrawable(Color.WHITE)));
        button.setFocusable(true);
        button.setOnClickListener(action);
    }

    private void showFilters(View anchor) {
        PopupMenu menu = new PopupMenu(context, anchor);
        for (Filter option : Filter.values()) {
            menu.getMenu().add(0, option.ordinal(), option.ordinal(), option.label)
                    .setCheckable(true).setChecked(option == filter);
        }
        menu.setOnMenuItemClickListener(item -> {
            filter = Filter.values()[item.getItemId()];
            filterButton.setSelected(filter != Filter.ALL);
            filterButton.setTextColor(filter == Filter.ALL ? KeyboardColorManager.INSTANCE.getTextColor()
                    : KeyboardColorManager.INSTANCE.getAccentColor());
            filterButton.setContentDescription(getResources().getString(R.string.clipboard_filter_active,
                    getResources().getString(filter.label)));
            updateFilteredRows();
            recyclerView.scrollToPosition(0);
            return true;
        });
        menu.show();
    }

    private void showOptions(View anchor) {
        PopupMenu menu = new PopupMenu(context, anchor);
        menu.getMenu().add(R.string.clipboard_edit_actions)
                .setCheckable(true).setChecked(editingBar.getVisibility() == VISIBLE);
        menu.setOnMenuItemClickListener(item -> {
            boolean show = editingBar.getVisibility() != VISIBLE;
            if (show) closeSearch();
            editingBar.setVisibility(show ? VISIBLE : GONE);
            return true;
        });
        menu.show();
    }

    private void toggleSearch() {
        if (searchInput.getVisibility() == VISIBLE) {
            closeSearch();
        } else {
            editingBar.setVisibility(GONE);
            searchInput.setVisibility(VISIBLE);
            searchInput.openKeys();
        }
        refreshSequence();
    }

    private void closeSearch() {
        if (searchInput != null) {
            searchInput.setVisibility(GONE);
            searchInput.reset();
        }
    }

    private List<ClipEntry> sequenceEligible() {
        List<ClipEntry> eligible = new ArrayList<>();
        for (ClipEntry entry : clipboardHistoryManager.getRecent()) {
            if (!entry.isImage() && !clipboardHistoryManager.isPasswordKeeperEntry(entry)) {
                eligible.add(entry);
            }
        }
        return eligible;
    }

    private ClipEntry nextEntry() {
        return sequence.next(sequenceEligible());
    }

    private void toggleSequence() {
        if (sequence.isActive()) {
            sequence.stop();
            refreshSequence();
        } else {
            startSequence();
        }
    }

    private void startSequence() {
        if (keyboardDelegate == null || !keyboardDelegate.canStartSequence()) return;
        List<Long> ids = new ArrayList<>();
        for (ClipEntry entry : filtered(sequenceEligible())) ids.add(entry.getId());
        if (ids.isEmpty()) {
            Toast.makeText(context, R.string.clipboard_sequence_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        sequence.start(ids);
        closeSearch();
        refreshSequence();
    }

    void refreshSequence() {
        if (sequenceButton == null) return;
        boolean allowed = keyboardDelegate != null && keyboardDelegate.canStartSequence();
        boolean active = allowed && sequence.isActive();
        sequenceButton.setVisibility(allowed ? VISIBLE : GONE);
        sequenceButton.setSelected(active);
        sequenceButton.setTextColor(active ? KeyboardColorManager.INSTANCE.getAccentColor()
                : KeyboardColorManager.INSTANCE.getTextColor());
        sequenceButton.setText(active ? R.string.clipboard_sequence_stop : R.string.clipboard_sequence);
        nextPanel.setVisibility(active && searchInput.getVisibility() != VISIBLE ? VISIBLE : GONE);
        ClipEntry next = active ? nextEntry() : null;
        nextAction.setText(next == null ? R.string.clipboard_sequence_restart : R.string.clipboard_sequence_next);
        nextPreview.setText(next == null ? getResources().getText(R.string.clipboard_sequence_done) : next.getText());
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    public void unregisteredListener() {
        this.clipboardHistoryManager.removeHistoryChangedListener(this);
    }

    @Override
    public void onPasteClip(ClipEntry entry) {
        if (keyboardDelegate == null) return;
        if (!keyboardDelegate.onPasteEntry(entry)) {
            Toast.makeText(context, R.string.clipboard_paste_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        sequence.pasted(entry.getId());
        long previous = revealClipId;
        revealClipId = entry.getId();
        if (!clipboardHistoryManager.promoteUsed(entry)) revealClipId = previous;
        refreshSequence();
        AudioAndHapticFeedbackManager.getInstance().performAudioAndHapticFeedback(-1, this);
    }

    @Override
    public void onCopyClip(ClipEntry entry) {
        long previous = revealClipId;
        revealClipId = entry.getId();
        if (!clipboardHistoryManager.copyToSystemClipboard(entry)) revealClipId = previous;
        // From Android 13 the system confirms every copy itself.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(this.context, R.string.clipboard_copy_toast_message, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onPinClip(ClipEntry entry, boolean pin) {
        this.clipboardHistoryManager.setPinned(entry.getId(), pin);
    }

    @Override
    public void onDeleteClip(ClipEntry entry) {
        this.clipboardHistoryManager.removeEntry(entry.getId());
    }

    @Override
    public void onShareClip(ClipEntry entry) {
        Intent intent = new Intent();
        intent.setAction(Intent.ACTION_SEND);
        intent.putExtra(Intent.EXTRA_TEXT, entry.getText());
        intent.setType("text/plain");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        this.context.startActivity(Intent.createChooser(intent, getResources().getText(R.string.send_to)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private void updateEmptyState() {
        // The manager is null until initialize(), yet show() can run before it. The history
        // decides, not the adapter: submitList() diffs asynchronously.
        if (this.emptyStateView == null || this.clipboardHistoryManager == null) {
            return;
        }
        this.emptyStateView.setVisibility(
                this.clipboardHistoryManager.getHistory().isEmpty() ? View.VISIBLE : View.GONE);
    }

    /** Cancels link-preview fetches; call when this view is replaced or destroyed. */
    public void release() {
        if (this.adapter != null) {
            this.adapter.getImageProvider().release();
        }
    }
}
