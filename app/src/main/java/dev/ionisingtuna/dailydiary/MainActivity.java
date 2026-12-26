package dev.ionisingtuna.dailydiary;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.sqlite.SQLiteConstraintException;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedDispatcher;

import java.io.File;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int PICK_PHOTO = 71, EXPORT_DIARY = 72, RESTORE_DIARY = 73, PAGE_SIZE = 25;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final String[] PROMPTS = {
        "What’s one small thing you want to remember about today?",
        "When did you feel most like yourself today?",
        "What surprised you recently?",
        "What do you wish you’d made more time for?",
        "What made today feel different from yesterday?",
        "What’s something kind that someone did for you?",
        "Describe a place you were today using three senses."
    };

    private DiaryStore store;
    private int paper, panel, ink, muted, accent, soft, onAccent, border;
    private LinearLayout root, results, photoArea;
    private EditText titleInput, bodyInput, tagsInput;
    private TextView words, dateButton, journalButton, favoriteButton;
    private ScrollView timelineScroll;
    private long filterJournal;
    private String query = "";
    private boolean favorites, anniversary;
    private LocalDate filterDate;
    private int limit = PAGE_SIZE, timelineY;
    private Editor editor;
    private PhotoJob photoJob;
    private boolean dark;
    private final Runnable searchUpdate = () -> { if (editor == null) refreshTimeline(true); };

    private static final class Editor {
        long id, journal;
        LocalDate day;
        String title = "", body = "", tags = "", pendingPhoto;
        boolean favorite, existingPhoto, removePhoto, dirty;
        Editor(long id, long journal, LocalDate day) { this.id = id; this.journal = journal; this.day = day; }
    }

    private static final class PhotoJob {
        private Runnable listener; // Accessed only on the main thread.
        private boolean done, success;
        final String filename = "draft-photo-" + UUID.randomUUID() + ".jpg";
        final File file;
        PhotoJob(ContentResolver resolver, Uri uri, File cache) {
            file = new File(cache, filename);
            IO.execute(() -> {
                boolean ok = false;
                try { Files.write(file.toPath(), DiaryPhoto.read(resolver, uri)); ok = true; }
                catch (Exception ignored) { file.delete(); }
                boolean result = ok;
                UI.post(() -> {
                    success = result; done = true;
                    if (listener != null) listener.run();
                });
            });
        }
        void observe(Runnable next) { listener = next; if (done && next != null) next.run(); }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        paper = color(dark ? "#151E1A" : "#F6F7F2"); panel = color(dark ? "#1E2C27" : "#FFFFFF");
        ink = color(dark ? "#EDF4EE" : "#192720"); muted = color(dark ? "#B0C6BA" : "#51675C");
        accent = color(dark ? "#ACE0C6" : "#246854"); soft = color(dark ? "#29483B" : "#E0EFE6");
        onAccent = color(dark ? "#14271E" : "#FFFFFF"); border = color(dark ? "#466057" : "#D9E4DC");
        store = new DiaryStore(this);
        Object retained = getLastNonConfigurationInstance();
        if (retained instanceof PhotoJob job) photoJob = job;
        clearOldDraftPhotos();
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(dark ? 0 : light, light);
            }
            if (Build.VERSION.SDK_INT < 35) {
                getWindow().setStatusBarColor(Color.TRANSPARENT);
                getWindow().setNavigationBarColor(Color.TRANSPARENT);
            }
        } else {
            getWindow().setStatusBarColor(paper); getWindow().setNavigationBarColor(paper);
            getWindow().getDecorView().setSystemUiVisibility(dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
        if (Build.VERSION.SDK_INT >= 33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
            OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
        if (state != null) restore(state);
        if (editor == null) showTimeline(); else showEditor();
        observePhotoJob();
    }

    @Override public Object onRetainNonConfigurationInstance() { return photoJob; }

    @Override protected void onDestroy() {
        UI.removeCallbacks(searchUpdate);
        if (photoJob != null) photoJob.observe(null);
        store.close();
        super.onDestroy();
    }

    private void restore(Bundle b) {
        filterJournal = b.getLong("filterJournal"); query = b.getString("query", "");
        favorites = b.getBoolean("favorites"); anniversary = b.getBoolean("anniversary");
        limit = b.getInt("limit", PAGE_SIZE); timelineY = b.getInt("scroll");
        if (b.containsKey("filterDate")) filterDate = LocalDate.parse(b.getString("filterDate"));
        if (b.getBoolean("editing")) {
            editor = new Editor(b.getLong("id"), b.getLong("journal"), LocalDate.parse(b.getString("day")));
            editor.title = b.getString("title", ""); editor.body = b.getString("body", ""); editor.tags = b.getString("tags", "");
            editor.favorite = b.getBoolean("favorite"); editor.dirty = b.getBoolean("dirty");
            editor.existingPhoto = b.getBoolean("existingPhoto"); editor.removePhoto = b.getBoolean("removePhoto");
            editor.pendingPhoto = b.getString("pendingPhoto");
            if (editor.pendingPhoto != null && !new File(getCacheDir(), editor.pendingPhoto).isFile()) editor.pendingPhoto = null;
        }
    }

    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putLong("filterJournal", filterJournal); b.putString("query", query);
        b.putBoolean("favorites", favorites); b.putBoolean("anniversary", anniversary);
        b.putInt("limit", limit); b.putInt("scroll", editor == null && timelineScroll != null ? timelineScroll.getScrollY() : timelineY);
        if (filterDate != null) b.putString("filterDate", filterDate.toString());
        if (editor != null) {
            snapshot(); b.putBoolean("editing", true); b.putLong("id", editor.id); b.putLong("journal", editor.journal);
            b.putString("day", editor.day.toString()); b.putString("title", editor.title); b.putString("body", editor.body);
            b.putString("tags", editor.tags); b.putBoolean("favorite", editor.favorite); b.putBoolean("dirty", editor.dirty);
            b.putBoolean("existingPhoto", editor.existingPhoto); b.putBoolean("removePhoto", editor.removePhoto);
            b.putString("pendingPhoto", editor.pendingPhoto);
        }
    }

    private static int color(String hex) { return Color.parseColor(hex); }
    private int dp(float n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private Locale locale() { return getResources().getConfiguration().getLocales().get(0); }
    private String dateLabel(LocalDate date) { return date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale())); }
    private String longDate(LocalDate date) { return date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale())); }
    private String monthLabel(YearMonth month) { return month.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale())); }
    private GradientDrawable round(int fill, int radius, int stroke) {
        GradientDrawable d = new GradientDrawable(); d.setColor(fill); d.setCornerRadius(dp(radius));
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }
    private RippleDrawable ripple(int fill, int radius, int stroke) {
        return new RippleDrawable(ColorStateList.valueOf(dark ? 0x26FFFFFF : 0x22000000), round(fill, radius, stroke),
            round(Color.WHITE, radius, 0));
    }
    private LinearLayout column() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout row() { LinearLayout l = new LinearLayout(this); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    private void pad(View v, int l, int t, int r, int b) { v.setPadding(dp(l), dp(t), dp(r), dp(b)); }
    private void stack(LinearLayout parent, View child) { parent.addView(child, new LinearLayout.LayoutParams(-1, -2)); }
    private void weighted(LinearLayout row, View v, float weight) { row.addView(v, new LinearLayout.LayoutParams(0, -2, weight)); }
    private void gap(LinearLayout l, int height) { l.addView(new View(this), new LinearLayout.LayoutParams(1, dp(height))); }
    private void gutter(LinearLayout l, int width) { l.addView(new View(this), new LinearLayout.LayoutParams(dp(width), 1)); }
    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this); view.setText(value); view.setTextSize(size); view.setTextColor(color);
        return view;
    }
    private TextView heading(String value, int size) {
        TextView view = text(value, size, ink); view.setTypeface(Typeface.create("serif", Typeface.BOLD));
        if (Build.VERSION.SDK_INT >= 28) view.setAccessibilityHeading(true);
        return view;
    }
    private Button button(String label, boolean primary, Runnable action) {
        Button b = new Button(this); b.setText(label); b.setAllCaps(false); b.setTextSize(14);
        b.setTextColor(primary ? onAccent : accent); b.setMinHeight(dp(48)); b.setMinimumHeight(dp(48));
        b.setMinWidth(0); b.setMinimumWidth(0); b.setStateListAnimator(null); pad(b, 10, 6, 10, 6);
        b.setBackground(ripple(primary ? accent : soft, 14, 0));
        b.setOnClickListener(v -> action.run()); return b;
    }
    private EditText input(String hint, String value, int max, boolean multi) {
        EditText field = new EditText(this); field.setTextColor(ink); field.setHintTextColor(muted);
        field.setTextSize(16); field.setHint(hint);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES |
            (multi ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        field.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | (multi ? 0 : EditorInfo.IME_ACTION_DONE));
        field.setText(value); field.setBackground(round(panel, 14, border)); pad(field, 14, 10, 14, 10);
        field.setMinHeight(dp(48));
        if (!multi) field.setSingleLine(); else field.setGravity(Gravity.TOP | Gravity.START);
        return field;
    }
    private void watch(EditText field, Runnable onChanged) {
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { onChanged.run(); }
            @Override public void afterTextChanged(Editable e) { }
        });
    }
    private void page() {
        root = column(); root.setBackgroundColor(paper); root.setFocusableInTouchMode(true);
        if (Build.VERSION.SDK_INT >= 30) root.setOnApplyWindowInsetsListener((v, windowInsets) -> {
            var space = windowInsets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(space.left, space.top, space.right, space.bottom); return WindowInsets.CONSUMED;
        });
        setContentView(root); root.requestFocus(); root.requestApplyInsets();
    }
    private ScrollView scroll(LinearLayout on, LinearLayout content) {
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        on.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1)); return scroll;
    }
    private void hideKeyboard() {
        View current = getCurrentFocus();
        if (current != null) {
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(current.getWindowToken(), 0); current.clearFocus();
        }
    }
    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }

    private void showTimeline() {
        UI.removeCallbacks(searchUpdate); page();
        LinearLayout header = column(); pad(header, 20, 12, 20, 10); stack(root, header);
        LinearLayout top = row(); stack(header, top);
        LinearLayout brand = column(); weighted(top, brand, 1);
        TextView eyebrow = text("YOUR JOURNAL", 11, accent); eyebrow.setLetterSpacing(.18f); stack(brand, eyebrow);
        stack(brand, heading("Daily Diary", 32));
        gutter(top, 10); top.addView(button("Menu", false, this::showMenu));
        gap(header, 10);
        EditText search = input("Search entries and tags", query, 120, false);
        search.setInputType(InputType.TYPE_CLASS_TEXT); search.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        stack(header, search);
        search.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return false;
            hideKeyboard(); UI.removeCallbacks(searchUpdate); refreshTimeline(true); return true;
        });
        watch(search, () -> {
            query = search.getText().toString(); limit = PAGE_SIZE; UI.removeCallbacks(searchUpdate); UI.postDelayed(searchUpdate, 180);
        });
        gap(header, 8);
        LinearLayout filters = row(); stack(header, filters);
        weighted(filters, button(journalName(filterJournal), false, this::chooseFilterJournal), 1.25f); gutter(filters, 6);
        weighted(filters, button("Calendar", false, () -> showCalendar(YearMonth.from(filterDate == null ? LocalDate.now() : filterDate))), 1); gutter(filters, 6);
        Button star = button("Favorites", favorites, () -> { favorites = !favorites; limit = PAGE_SIZE; timelineY = 0; showTimeline(); });
        star.setContentDescription(favorites ? "Favorites filter on" : "Favorites filter off"); weighted(filters, star, 1);
        LinearLayout content = column(); pad(content, 20, 4, 20, 14);
        results = content; timelineScroll = scroll(root, content);
        LinearLayout bottom = column(); pad(bottom, 20, 4, 20, 10);
        stack(bottom, button("+  New entry", true, () -> openEditor(0, null))); stack(root, bottom);
        refreshTimeline(false);
        ScrollView target = timelineScroll;
        if (timelineY > 0) target.post(() -> target.scrollTo(0, timelineY));
    }

    private void refreshTimeline(boolean top) {
        if (editor != null || results == null) return;
        final int position = top ? 0 : timelineScroll.getScrollY(); results.removeAllViews();
        LinearLayout section = row(); stack(results, section);
        String name = anniversary ? "On This Day" : filterDate == null ? "Timeline" : dateLabel(filterDate);
        weighted(section, heading(name, 23), 1f);
        if (filterDate != null || anniversary) {
            section.addView(button("Clear date", false, () -> {
                filterDate = null; anniversary = false; limit = PAGE_SIZE; timelineY = 0; showTimeline();
            }));
        }
        gap(results, 8);
        var filter = new DiaryStore.Filter(filterJournal, query.trim(), filterDate, favorites, anniversary);
        List<DiaryStore.Entry> entries = store.entries(filter, limit + 1);
        if (entries.isEmpty()) {
            LinearLayout empty = column(); pad(empty, 16, 18, 16, 18); empty.setBackground(round(panel, 18, border));
            boolean filtered = !query.trim().isEmpty() || filterDate != null || favorites || anniversary;
            stack(empty, heading(filtered ? "No matching entries" : "A page for today", 21)); gap(empty, 5);
            stack(empty, text(filtered ? "Try another date, search, or filter." : "Write a few lines about something you want to remember.", 15, muted));
            if (!filtered) { gap(empty, 12); stack(empty, button("Try a writing prompt", false, this::openPrompt)); }
            stack(results, empty);
        }
        String prior = "";
        for (int i = 0; i < Math.min(limit, entries.size()); i++) {
            DiaryStore.Entry e = entries.get(i);
            if (!e.day().equals(prior)) {
                if (i > 0) gap(results, 6);
                TextView day = text(longDate(LocalDate.parse(e.day())), 13, muted);
                day.setTypeface(Typeface.DEFAULT, Typeface.BOLD); if (Build.VERSION.SDK_INT >= 28) day.setAccessibilityHeading(true);
                stack(results, day); gap(results, 6); prior = e.day();
            }
            LinearLayout card = column(); card.setBackground(ripple(panel, 16, border)); pad(card, 15, 13, 15, 13);
            String details = e.journalName() + (e.favorite() ? "  ·  ★ Favorite" : "") + (e.photo() ? "  ·  Photo" : "");
            TextView label = text(details, 12, accent); label.setMaxLines(1); stack(card, label);
            String summary = e.body().trim().replaceAll("\\s+", " ");
            String title = e.title();
            if (title.isEmpty()) title = summary.isEmpty() ? "Photo entry" : "Untitled entry";
            TextView titleView = text(title, 19, ink); titleView.setTypeface(Typeface.create("serif", Typeface.BOLD));
            titleView.setMaxLines(2); titleView.setEllipsize(android.text.TextUtils.TruncateAt.END); stack(card, titleView);
            if (!summary.isEmpty()) {
                TextView excerpt = text(summary, 15, muted); excerpt.setMaxLines(3);
                excerpt.setEllipsize(android.text.TextUtils.TruncateAt.END); stack(card, excerpt);
            }
            if (!e.tags().isEmpty()) {
                TextView tags = text(e.tags(), 12, accent); pad(tags, 0, 5, 0, 0); tags.setMaxLines(2); stack(card, tags);
            }
            card.setFocusable(true);
            card.setContentDescription(String.join(". ", details, title, summary, e.tags()));
            for (int c = 0; c < card.getChildCount(); c++) card.getChildAt(c).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            card.setOnClickListener(v -> openEditor(e.id(), null)); stack(results, card); gap(results, 8);
        }
        if (entries.size() > limit) stack(results, button("Load more entries", false, () -> {
            limit += PAGE_SIZE; refreshTimeline(false);
        }));
        timelineScroll.scrollTo(0, position);
    }

    private String journalName(long id) {
        if (id == 0) return "All journals";
        for (DiaryStore.Journal journal : store.journals()) if (journal.id() == id) return journal.name();
        return "Personal";
    }

    private void chooseFilterJournal() {
        List<DiaryStore.Journal> journals = store.journals();
        String[] names = new String[journals.size() + 1]; names[0] = "All journals";
        for (int i = 0; i < journals.size(); i++) names[i + 1] = journals.get(i).name();
        new AlertDialog.Builder(this).setTitle("Journals").setItems(names, (d, which) -> {
            filterJournal = which == 0 ? 0 : journals.get(which - 1).id(); limit = PAGE_SIZE; timelineY = 0; showTimeline();
        }).setNegativeButton("Cancel", null).setPositiveButton("New journal", (d, which) -> journalDialog(null)).show();
    }

    private void chooseEditorJournal() {
        List<DiaryStore.Journal> journals = store.journals();
        String[] names = journals.stream().map(DiaryStore.Journal::name).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle("Move to journal").setItems(names, (d, which) -> {
            long id = journals.get(which).id();
            if (id != editor.journal) { editor.journal = id; editor.dirty = true; }
            journalButton.setText(names[which]);
        }).setNegativeButton("Cancel", null).setPositiveButton("New journal", (d, which) -> journalDialog(null)).show();
    }

    private void journalDialog(DiaryStore.Journal existing) {
        EditText name = input("Journal name", existing == null ? "" : existing.name(), 40, false);
        LinearLayout content = column(); pad(content, 22, 8, 22, 0); stack(content, name);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(existing == null ? "New journal" : "Rename journal")
            .setView(content).setNegativeButton("Cancel", null).setPositiveButton("Save", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = name.getText().toString().trim();
            if (value.isEmpty()) { name.setError("Enter a name"); return; }
            try {
                long id;
                if (existing == null) id = store.createJournal(value);
                else { id = existing.id(); store.renameJournal(id, value); }
                dialog.dismiss();
                if (editor != null) { editor.journal = id; editor.dirty = true; journalButton.setText(value); }
                else { filterJournal = id; limit = PAGE_SIZE; timelineY = 0; showTimeline(); }
            } catch (SQLiteConstraintException e) { name.setError("A journal with that name already exists"); }
            catch (RuntimeException e) { name.setError("Couldn’t save this journal"); }
        }));
        dialog.show();
    }

    private void showCalendar(YearMonth month) {
        hideKeyboard();
        var grid = column(); pad(grid, 10, 4, 10, 4);
        ScrollView scroll = new ScrollView(this); scroll.addView(grid);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Calendar").setView(scroll)
            .setNeutralButton("Today", (d, w) -> setDateFilter(LocalDate.now()))
            .setNegativeButton("Close", null).create();
        calendarMonth(dialog, grid, month); dialog.show();
    }

    private void calendarMonth(AlertDialog dialog, LinearLayout grid, YearMonth month) {
        grid.removeAllViews();
        LinearLayout navigation = row(); stack(grid, navigation);
        Button prev = button("‹", false, () -> calendarMonth(dialog, grid, month.minusMonths(1)));
        prev.setContentDescription("Previous month"); navigation.addView(prev, new LinearLayout.LayoutParams(dp(48), -2));
        TextView caption = heading(monthLabel(month), 18); caption.setGravity(Gravity.CENTER); weighted(navigation, caption, 1);
        Button next = button("›", false, () -> calendarMonth(dialog, grid, month.plusMonths(1)));
        next.setContentDescription("Next month"); navigation.addView(next, new LinearLayout.LayoutParams(dp(48), -2));
        gap(grid, 6);
        Set<LocalDate> withEntries = store.days(month, filterJournal);
        List<LocalDate> dates = DiaryText.calendarCells(month, locale()); LinearLayout week = row(); stack(grid, week);
        DateTimeFormatter weekday = DateTimeFormatter.ofPattern("EEEEE", locale());
        for (int i = 0; i < 7; i++) {
            TextView day = text(dates.get(i).format(weekday), 12, muted); day.setGravity(Gravity.CENTER); weighted(week, day, 1);
        }
        for (int i = 0; i < dates.size(); i++) {
            if (i % 7 == 0) { week = row(); stack(grid, week); }
            LocalDate date = dates.get(i);
            if (!YearMonth.from(date).equals(month)) { weighted(week, new View(this), 1); continue; }
            boolean hasEntry = withEntries.contains(date);
            Button cell = button(Integer.toString(date.getDayOfMonth()), date.equals(filterDate), () -> {
                dialog.dismiss(); setDateFilter(date);
            });
            int fill = date.equals(filterDate) ? accent : hasEntry ? soft : panel;
            cell.setBackground(ripple(fill, 12, date.equals(LocalDate.now()) ? accent : 0));
            cell.setTextColor(date.equals(filterDate) ? onAccent : ink); pad(cell, 0, 0, 0, 0);
            cell.setContentDescription(longDate(date) + (hasEntry ? ", has entries" : ", no entries"));
            weighted(week, cell, 1);
        }
        TextView legend = text("Highlighted days have entries. Tap a day to see what you wrote.", 12, muted);
        pad(legend, 4, 8, 4, 0); stack(grid, legend);
    }

    private void setDateFilter(LocalDate date) {
        filterDate = date; anniversary = false; limit = PAGE_SIZE; timelineY = 0; showTimeline();
    }

    private void showMenu() {
        String[] options = {"Writing prompt", "On This Day", "Rename a journal", "Export diary ZIP", "Restore diary ZIP", "About Daily Diary"};
        new AlertDialog.Builder(this).setTitle("Daily Diary").setItems(options, (d, which) -> {
            switch (which) {
                case 0 -> openPrompt();
                case 1 -> { filterDate = null; anniversary = true; limit = PAGE_SIZE; timelineY = 0; showTimeline(); }
                case 2 -> {
                    List<DiaryStore.Journal> journals = store.journals();
                    new AlertDialog.Builder(this).setTitle("Rename a journal").setItems(
                        journals.stream().map(DiaryStore.Journal::name).toArray(String[]::new),
                        (j, i) -> journalDialog(journals.get(i))).setNegativeButton("Cancel", null).show();
                }
                case 3 -> new AlertDialog.Builder(this).setTitle("Export your diary?")
                    .setMessage("The ZIP contains every journal, entry, and attached photo. It isn’t password-protected. Choose a location you trust.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Choose location", (x, y) -> startActivityForResult(
                        new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip")
                            .putExtra(Intent.EXTRA_TITLE, "daily-diary-" + LocalDate.now() + ".zip"), EXPORT_DIARY)).show();
                case 4 -> chooseBackup();
                case 5 -> new AlertDialog.Builder(this).setTitle("About Daily Diary")
                    .setMessage("An independent, offline journal. Entries stay in this app’s private storage unless you choose to export them. The app doesn’t add its own encryption or screen lock. Uninstalling the app deletes the local diary.")
                    .setPositiveButton("Done", null).show();
                default -> { }
            }
        }).setNegativeButton("Close", null).show();
    }

    private void openPrompt() {
        String prompt = PROMPTS[Math.floorMod(LocalDate.now().toEpochDay(), PROMPTS.length)];
        new AlertDialog.Builder(this).setTitle("A prompt for today").setMessage(prompt).setNegativeButton("Not now", null)
            .setPositiveButton("Write about it", (d, w) -> openEditor(0, prompt)).show();
    }

    private void openEditor(long id, String prompt) {
        hideKeyboard(); timelineY = timelineScroll.getScrollY();
        if (id == 0) {
            editor = new Editor(0, filterJournal == 0 ? DiaryStore.DEFAULT_JOURNAL : filterJournal,
                prompt != null || filterDate == null ? LocalDate.now() : filterDate);
            if (prompt != null) editor.body = prompt + "\n\n";
        } else {
            DiaryStore.Entry entry = store.entry(id);
            if (entry == null) { toast("This entry no longer exists."); refreshTimeline(false); return; }
            editor = new Editor(id, entry.journalId(), LocalDate.parse(entry.day()));
            editor.title = entry.title(); editor.body = entry.body(); editor.tags = entry.tags();
            editor.favorite = entry.favorite(); editor.existingPhoto = entry.photo();
        }
        showEditor();
    }

    private void showEditor() {
        page();
        LinearLayout bar = row(); pad(bar, 20, 10, 20, 6); stack(root, bar);
        bar.addView(button("Back", false, this::back)); gutter(bar, 10);
        TextView heading = heading(editor.id == 0 ? "New entry" : "Edit entry", 25);
        weighted(bar, heading, 1f); gutter(bar, 8);
        bar.addView(button("Save", true, this::saveEntry));
        LinearLayout content = column(); pad(content, 20, 5, 20, 22); scroll(root, content);
        LinearLayout options = row(); stack(content, options);
        dateButton = button(dateLabel(editor.day), false, this::editDate);
        dateButton.setContentDescription("Entry date: " + longDate(editor.day));
        weighted(options, dateButton, 1); gutter(options, 6);
        journalButton = button(journalName(editor.journal), false, this::chooseEditorJournal);
        weighted(options, journalButton, 1); gap(content, 7);
        favoriteButton = button("", false, () -> { editor.favorite = !editor.favorite; editor.dirty = true; updateFavorite(); });
        updateFavorite(); stack(content, favoriteButton); gap(content, 12);
        titleInput = input("Title (optional)", editor.title, DiaryText.MAX_TITLE, false);
        titleInput.setTypeface(Typeface.create("serif", Typeface.BOLD)); titleInput.setTextSize(22); stack(content, titleInput); gap(content, 8);
        bodyInput = input("What’s worth remembering?", editor.body, DiaryText.MAX_BODY, true);
        bodyInput.setMinLines(7); bodyInput.setTextSize(17); bodyInput.setLineSpacing(dp(4), 1); stack(content, bodyInput);
        words = text("", 12, muted); pad(words, 4, 4, 4, 8); stack(content, words); updateWords();
        tagsInput = input("Tags, separated by commas", editor.tags, 520, false); stack(content, tagsInput); gap(content, 10);
        photoArea = column(); stack(content, photoArea); updatePhoto();
        if (editor.id > 0) {
            gap(content, 10); stack(content, button("Delete entry…", false, this::confirmDelete));
        }
        root.requestFocus();
        watch(titleInput, () -> editor.dirty = true);
        watch(bodyInput, () -> { editor.dirty = true; updateWords(); });
        watch(tagsInput, () -> editor.dirty = true);
    }

    private void editDate() {
        LocalDate at = editor.day;
        new DatePickerDialog(this, (v, y, m, day) -> {
            LocalDate next = LocalDate.of(y, m + 1, day);
            if (!editor.day.equals(next)) { editor.day = next; editor.dirty = true; }
            dateButton.setText(dateLabel(next)); dateButton.setContentDescription("Entry date: " + longDate(next));
        }, at.getYear(), at.getMonthValue() - 1, at.getDayOfMonth()).show();
    }

    private void updateFavorite() { favoriteButton.setText(editor.favorite ? "★  Favorited · tap to remove" : "☆  Mark as favorite"); }
    private void updateWords() {
        int count = DiaryText.words(bodyInput.getText().toString(), locale());
        words.setText(getResources().getQuantityString(R.plurals.word_count, count, count));
    }

    private byte[] pendingPhoto() throws java.io.IOException {
        return editor.pendingPhoto == null ? null : Files.readAllBytes(new File(getCacheDir(), editor.pendingPhoto).toPath());
    }

    private void updatePhoto() {
        photoArea.removeAllViews();
        boolean photo = editor.pendingPhoto != null || (editor.existingPhoto && !editor.removePhoto);
        if (photo) {
            try {
                byte[] bytes = editor.pendingPhoto != null ? pendingPhoto() : store.photo(editor.id);
                if (bytes != null) {
                    BitmapFactory.Options options = new BitmapFactory.Options(); options.inSampleSize = 2;
                    ImageView image = new ImageView(this); image.setContentDescription("Attached photo");
                    image.setBackground(round(soft, 12, 0)); image.setClipToOutline(true);
                    image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    image.setImageBitmap(BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options));
                    photoArea.addView(image, new LinearLayout.LayoutParams(-1, dp(200))); gap(photoArea, 6);
                }
            } catch (Exception ignored) { stack(photoArea, text("Photo preview unavailable", 14, muted)); }
        }
        LinearLayout controls = row(); stack(photoArea, controls);
        Button pick = button(photoJob != null ? "Adding photo…" : photo ? "Replace photo" : "Add photo", false, this::pickPhoto);
        pick.setEnabled(photoJob == null); weighted(controls, pick, 1);
        if (photo) {
            gutter(controls, 6);
            Button remove = button("Remove photo", false, () -> {
                deleteDraftPhoto(); editor.removePhoto = true; editor.dirty = true; updatePhoto();
            });
            remove.setEnabled(photoJob == null); weighted(controls, remove, 1);
        }
    }

    private void pickPhoto() {
        hideKeyboard();
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), PICK_PHOTO);
    }

    private void observePhotoJob() {
        if (photoJob != null) {
            photoJob.observe(this::finishPhotoJob);
        }
    }

    private void finishPhotoJob() {
        PhotoJob job = photoJob;
        photoJob = null;
        job.observe(null);
        if (editor == null || !job.success) {
            job.file.delete();
            if (editor != null) toast("Couldn’t add that photo. Try another image.");
        } else {
            deleteDraftPhoto(); editor.pendingPhoto = job.filename; editor.removePhoto = false; editor.dirty = true;
        }
        if (editor != null) updatePhoto();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (request == PICK_PHOTO && editor != null && photoJob == null) {
            photoJob = new PhotoJob(getApplicationContext().getContentResolver(), uri, getCacheDir());
            updatePhoto(); observePhotoJob();
        } else if (request == EXPORT_DIARY) export(uri);
        else if (request == RESTORE_DIARY) restore(uri);
    }

    private void chooseBackup() {
        if (!store.canRestore()) {
            toast("Restore is only available on a new, empty diary. Nothing has changed.");
            return;
        }
        new AlertDialog.Builder(this).setTitle("Restore diary ZIP?")
                .setMessage("Choose a ZIP exported by Daily Diary. Restore copies its journals, entries and photos into this empty diary.")
                .setNegativeButton("Cancel", null).setPositiveButton("Choose backup", (d, w) -> {
                    try {
                        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                                .setType("application/zip"), RESTORE_DIARY);
                    } catch (android.content.ActivityNotFoundException e) { toast("No file picker is available."); }
                }).show();
    }

    private void restore(Uri uri) {
        var app = getApplicationContext();
        toast("Restoring your diary…");
        IO.execute(() -> {
            try (var restoreStore = new DiaryStore(app);
                 var source = app.getContentResolver().openInputStream(uri)) {
                if (source == null) throw new java.io.IOException("No backup source");
                int count = restoreStore.restore(source);
                UI.post(() -> {
                    Toast.makeText(app, count == 1 ? "Restored 1 entry." : "Restored " + count + " entries.", Toast.LENGTH_LONG).show();
                    if (!isDestroyed() && !isFinishing() && editor == null) {
                        filterJournal = 0; filterDate = null; anniversary = false; favorites = false; query = "";
                        limit = PAGE_SIZE; timelineY = 0;
                        showTimeline();
                    }
                });
            } catch (Exception e) {
                UI.post(() -> Toast.makeText(app, "Restore didn’t finish. The existing diary has not changed.", Toast.LENGTH_LONG).show());
            }
        });
    }

    private void export(Uri uri) {
        var app = getApplicationContext();
        toast("Preparing diary ZIP…");
        IO.execute(() -> {
            String message;
            try (var exportStore = new DiaryStore(app)) {
                var output = app.getContentResolver().openOutputStream(uri, "wt");
                if (output == null) throw new java.io.IOException("No writable output");
                exportStore.export(output); message = "Diary ZIP saved.";
            } catch (Exception e) { message = "Export didn’t finish. The selected file may be incomplete."; }
            String result = message; UI.post(() -> Toast.makeText(app, result, Toast.LENGTH_LONG).show());
        });
    }

    private void snapshot() {
        if (titleInput == null) return;
        editor.title = titleInput.getText().toString(); editor.body = bodyInput.getText().toString();
        editor.tags = tagsInput.getText().toString();
    }

    private void saveEntry() {
        if (photoJob != null) { toast("Wait for the photo to finish adding."); return; }
        snapshot();
        if (editor.title.trim().isEmpty() && editor.body.trim().isEmpty() && editor.pendingPhoto == null &&
                (!editor.existingPhoto || editor.removePhoto)) {
            toast("Write something or add a photo first."); return;
        }
        try {
            store.save(new DiaryStore.Draft(editor.id, editor.journal, editor.day, editor.title, editor.body, editor.tags,
                editor.favorite, editor.removePhoto, pendingPhoto()));
        } catch (Exception e) { toast("Couldn’t save the entry. Your edits are still here."); return; }
        closeEditor(); toast("Entry saved.");
    }

    private void confirmDelete() {
        if (photoJob != null) { toast("Wait for the photo to finish adding."); return; }
        new AlertDialog.Builder(this).setTitle("Delete this entry?").setMessage("This also deletes its attached photo from Daily Diary.")
            .setNegativeButton("Cancel", null).setPositiveButton("Delete entry", (d, w) -> {
                try { store.delete(editor.id); }
                catch (RuntimeException e) { toast("Couldn’t delete the entry."); return; }
                closeEditor(); toast("Entry deleted.");
            }).show();
    }

    @Override public void onBackPressed() { back(); }
    private void back() {
        if (editor == null) { finish(); return; }
        if (photoJob != null) { toast("Wait for the photo to finish adding."); return; }
        if (!editor.dirty) { closeEditor(); return; }
        new AlertDialog.Builder(this).setTitle("Leave without saving?").setMessage("Your unsaved changes will be lost.")
            .setNegativeButton("Keep editing", null).setPositiveButton("Discard changes", (d, w) -> closeEditor()).show();
    }

    private void closeEditor() {
        hideKeyboard(); deleteDraftPhoto(); editor = null; titleInput = null; bodyInput = null; tagsInput = null; showTimeline();
    }

    private void deleteDraftPhoto() {
        if (editor.pendingPhoto != null) { new File(getCacheDir(), editor.pendingPhoto).delete(); editor.pendingPhoto = null; }
    }

    private void clearOldDraftPhotos() {
        long cutoff = System.currentTimeMillis() - 7L * 86_400_000;
        File[] stale = getCacheDir().listFiles(f -> f.getName().startsWith("draft-photo-") && f.lastModified() < cutoff);
        if (stale != null) for (File file : stale) file.delete();
    }
}
