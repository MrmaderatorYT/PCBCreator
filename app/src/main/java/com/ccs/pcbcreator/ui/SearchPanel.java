package com.ccs.pcbcreator.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.*;

import com.ccs.pcbcreator.R;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/** A search field with a single source of truth for the visible rows and their actions. */
public final class SearchPanel<T> extends LinearLayout {
    private final ListView list;
    private final List<T> results = new ArrayList<>();

    public SearchPanel(
            Context c,
            String hint,
            Function<String, List<T>> search,
            Function<T, String> title,
            Function<T, String> subtitle,
            Function<T, String> key,
            Function<T, Integer> image) {
        super(c);
        boolean uk =
                "uk".equals(getResources().getConfiguration().getLocales().get(0).getLanguage());
        setOrientation(VERTICAL);
        setPadding(Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12), 0);

        FrameLayout body = new FrameLayout(c);
        list = new ListView(c);
        list.setDivider(null);
        body.addView(list);
        TextView empty =
                Ui.text(
                        c,
                        uk ? "Збігів немає. Змініть запит." : "No matches. Try another search.",
                        16,
                        Ui.MUTED);
        empty.setGravity(Gravity.CENTER);
        empty.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(empty);
        list.setEmptyView(empty);
        addView(body, new LayoutParams(-1, Ui.dp(c, 408), 1));

        BaseAdapter adapter =
                new BaseAdapter() {
                    @Override
                    public int getCount() {
                        return results.size();
                    }

                    @Override
                    public String getItem(int i) {
                        return key.apply(results.get(i));
                    }

                    @Override
                    public long getItemId(int i) {
                        return i;
                    }

                    @Override
                    public View getView(int position, View recycled, ViewGroup parent) {
                        ResultRow row = recycled == null ? new ResultRow(c) : (ResultRow) recycled;
                        T item = results.get(position);
                        row.heading.setText(title.apply(item));
                        row.supporting.setText(subtitle.apply(item));
                        row.icon.setImageResource(image.apply(item));
                        return row;
                    }
                };
        list.setAdapter(adapter);
        addView(
                searchField(
                        c,
                        hint,
                        value -> {
                            results.clear();
                            results.addAll(search.apply(value));
                            adapter.notifyDataSetChanged();
                            list.setSelection(0);
                        }),
                0);
    }

    static LinearLayout searchField(Context c, String hint, Consumer<String> search) {
        boolean uk =
                "uk".equals(c.getResources().getConfiguration().getLocales().get(0).getLanguage());
        LinearLayout field = Ui.row(c);
        field.setBackground(Ui.shape(c, c.getColor(R.color.container), 28));
        EditText query = Ui.input(c, "", hint);
        query.setBackground(null);
        query.setPadding(Ui.dp(c, 16), 0, 0, 0);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        Ui.leadingIcon(query, R.drawable.ic_search, 22);
        field.addView(query, new LayoutParams(0, -2, 1));
        ImageButton clear =
                Ui.iconButton(
                        c,
                        uk ? "Очистити пошук" : "Clear search",
                        R.drawable.ic_close,
                        () -> query.setText(""));
        field.addView(clear);
        clear.setVisibility(GONE);
        query.addTextChangedListener(
                new TextWatcher() {
                    public void beforeTextChanged(
                            CharSequence s, int start, int count, int after) {}

                    public void onTextChanged(CharSequence s, int start, int before, int count) {}

                    public void afterTextChanged(Editable value) {
                        clear.setVisibility(value.length() == 0 ? GONE : VISIBLE);
                        search.accept(value.toString().trim());
                    }
                });
        search.accept("");
        return field;
    }

    public void setFooter(String caption) {
        if (getResources().getConfiguration().screenHeightDp >= 500)
            addView(Ui.text(getContext(), caption, 13, Ui.MUTED));
    }

    public void onChoose(Consumer<T> choose) {
        list.setOnItemClickListener((parent, v, i, id) -> choose.accept(results.get(i)));
    }

    public void onHold(Consumer<T> options) {
        list.setOnItemLongClickListener(
                (parent, v, i, id) -> {
                    options.accept(results.get(i));
                    return true;
                });
    }

    private static final class ResultRow extends LinearLayout {
        final ImageView icon;
        final TextView heading, supporting;

        ResultRow(Context c) {
            super(c);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(Ui.dp(c, 68));
            setPadding(Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 8));
            icon = new ImageView(c);
            icon.setBackground(Ui.shape(c, c.getColor(R.color.primary_container), 20));
            icon.setScaleType(ImageView.ScaleType.CENTER);
            icon.setImageTintList(
                    android.content.res.ColorStateList.valueOf(
                            c.getColor(R.color.on_primary_container)));
            addView(icon, new LayoutParams(Ui.dp(c, 40), Ui.dp(c, 40)));
            LinearLayout lines = Ui.column(c);
            heading = Ui.text(c, "", 16, Ui.TEXT);
            heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            heading.setPadding(Ui.dp(c, 16), 0, 0, 0);
            supporting = Ui.text(c, "", 13, Ui.MUTED);
            supporting.setPadding(Ui.dp(c, 16), Ui.dp(c, 2), 0, 0);
            lines.addView(heading);
            lines.addView(supporting);
            addView(lines, new LayoutParams(0, -2, 1));
        }
    }
}
