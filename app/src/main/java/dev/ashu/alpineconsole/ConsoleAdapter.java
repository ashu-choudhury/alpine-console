package dev.ashu.alpineconsole;

import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * A console made of real TextViews, one per line.
 *
 * Nothing is drawn to a canvas: every line is a text node the accessibility
 * framework can read, scroll and select like any other list.
 */
public class ConsoleAdapter extends RecyclerView.Adapter<ConsoleAdapter.Row> {

    private static final int MAX_LINES = 600;

    private final List<CharSequence> lines = new ArrayList<>();
    private boolean lastIsPartial = true;

    public ConsoleAdapter() {
        lines.add("");
    }

    static class Row extends RecyclerView.ViewHolder {
        final TextView text;

        Row(TextView view) {
            super(view);
            text = view;
        }
    }

    @NonNull
    @Override
    public Row onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        TextView view = new TextView(parent.getContext());
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        view.setTypeface(Typeface.MONOSPACE);
        view.setTextColor(0xffe6e6e6);
        view.setTextIsSelectable(true);
        view.setGravity(Gravity.START);
        view.setPadding(12, 2, 12, 2);
        view.setLayoutParams(new RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return new Row(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Row holder, int position) {
        holder.text.setText(lines.get(position));
    }

    @Override
    public int getItemCount() {
        return lines.size();
    }

    public void setPartial(CharSequence text) {
        CharSequence value = text == null ? "" : text;
        int last = lines.size() - 1;
        if (lastIsPartial) {
            lines.set(last, value);
            notifyItemChanged(last);
        } else {
            lines.add(value);
            lastIsPartial = true;
            notifyItemInserted(lines.size() - 1);
        }
    }

    public void commitLine(CharSequence text) {
        setPartial(text);
        lastIsPartial = false;
        lines.add("");
        lastIsPartial = true;
        notifyItemInserted(lines.size() - 1);
        while (lines.size() > MAX_LINES) {
            lines.remove(0);
            notifyItemRemoved(0);
        }
    }

    public CharSequence textAt(int index) {
        if (index < 0 || index >= lines.size()) return "";
        return lines.get(index).toString();
    }
}
