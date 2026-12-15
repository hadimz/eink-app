package org.einkdash.ha;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * Browse mode: every entity, tap to tick/untick.
 * Arrange mode: only the ticked ones, in dashboard order, with Up/Down buttons.
 */
public class EntityPickerActivity extends Activity {
    private static final String ALL = "All domains";

    private final Handler ui = new Handler();
    private final Map<String, Entity> byId = new HashMap<String, Entity>();
    private final List<Entity> all = new ArrayList<Entity>();
    private final List<String> shown = new ArrayList<String>();
    private ArrayList<String> selected;
    private boolean arrange;

    private EditText filter;
    private Spinner domain;
    private TextView status;
    private Button arrangeBtn;
    private Adapter adapter;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.activity_picker);

        Intent in = getIntent();
        selected = saved != null ? saved.getStringArrayList("selected") : in.getStringArrayListExtra("selected");
        if (selected == null) selected = new ArrayList<String>();

        filter = (EditText) findViewById(R.id.filter);
        domain = (Spinner) findViewById(R.id.domain);
        status = (TextView) findViewById(R.id.status);
        arrangeBtn = (Button) findViewById(R.id.arrange);
        ListView list = (ListView) findViewById(R.id.list);
        adapter = new Adapter();
        list.setAdapter(adapter);

        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (arrange) return;
                String eid = shown.get(position);
                if (selected.contains(eid)) selected.remove(eid);
                else selected.add(eid);
                adapter.notifyDataSetChanged();
                updateStatus();
            }
        });
        filter.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) { refresh(); }
        });
        domain.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { refresh(); }
            public void onNothingSelected(AdapterView<?> p) {}
        });
        arrangeBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                arrange = !arrange;
                refresh();
            }
        });
        findViewById(R.id.done).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Intent out = new Intent();
                out.putStringArrayListExtra("selected", selected);
                setResult(RESULT_OK, out);
                finish();
                overridePendingTransition(0, 0);
            }
        });

        setDomains(new ArrayList<String>());
        refresh();
        load(new HaClient(in.getStringExtra("url"), in.getStringExtra("token"), in.getBooleanExtra("insecure", false)));
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putStringArrayList("selected", selected);
    }

    private void load(final HaClient client) {
        status.setText("Loading entities...");
        new Thread(new Runnable() {
            public void run() {
                List<Entity> got = null;
                String err = null;
                try {
                    got = client.getStates();
                } catch (Exception ex) {
                    err = HaClient.describe(ex);
                }
                final List<Entity> result = got;
                final String error = err;
                ui.post(new Runnable() {
                    public void run() {
                        if (isFinishing()) return;
                        if (error != null) {
                            status.setText("Failed: " + error);
                            return;
                        }
                        Collections.sort(result, new Comparator<Entity>() {
                            public int compare(Entity a, Entity b) {
                                int c = a.domain.compareTo(b.domain);
                                return c != 0 ? c : a.name().compareToIgnoreCase(b.name());
                            }
                        });
                        all.clear();
                        all.addAll(result);
                        TreeSet<String> domains = new TreeSet<String>();
                        for (Entity e : result) {
                            byId.put(e.id, e);
                            domains.add(e.domain);
                        }
                        setDomains(new ArrayList<String>(domains));
                        refresh();
                    }
                });
            }
        }).start();
    }

    private void setDomains(List<String> domains) {
        List<String> items = new ArrayList<String>();
        items.add(ALL);
        items.addAll(domains);
        ArrayAdapter<String> a = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        domain.setAdapter(a);
    }

    private void refresh() {
        shown.clear();
        String q = filter.getText().toString().trim().toLowerCase(Locale.getDefault());
        Object d = domain.getSelectedItem();
        String dom = d == null || ALL.equals(d) ? null : d.toString();

        if (arrange) {
            shown.addAll(selected);
        } else {
            for (Entity e : all) {
                if (dom != null && !dom.equals(e.domain)) continue;
                if (q.length() > 0 && !e.id.toLowerCase(Locale.getDefault()).contains(q)
                        && !e.name().toLowerCase(Locale.getDefault()).contains(q)) continue;
                shown.add(e.id);
            }
        }
        filter.setEnabled(!arrange);
        domain.setEnabled(!arrange);
        arrangeBtn.setText(arrange ? "Browse" : "Arrange");
        adapter.notifyDataSetChanged();
        updateStatus();
    }

    private void updateStatus() {
        if (all.isEmpty() && !arrange && status.getText().toString().startsWith("Failed")) return;
        String s = selected.size() + " selected";
        if (arrange) s += " - Up/Down sets dashboard order";
        else if (!all.isEmpty()) s += " of " + all.size() + " (showing " + shown.size() + ")";
        else s = "Loading entities... " + s;
        status.setText(s);
    }

    private void move(String id, int delta) {
        int i = selected.indexOf(id);
        int j = i + delta;
        if (i < 0 || j < 0 || j >= selected.size()) return;
        Collections.swap(selected, i, j);
        refresh();
    }

    private final class Adapter extends BaseAdapter {
        public int getCount() { return shown.size(); }
        public Object getItem(int position) { return shown.get(position); }
        public long getItemId(int position) { return position; }

        public View getView(int position, View convert, ViewGroup parent) {
            Row row = convert != null ? (Row) convert.getTag() : new Row();
            final String id = shown.get(position);
            Entity e = byId.get(id);
            boolean on = selected.contains(id);

            row.check.setChecked(on);
            row.check.setVisibility(arrange ? View.GONE : View.VISIBLE);
            row.name.setText(arrange ? (position + 1) + ". " + (e != null ? e.name() : id) : (e != null ? e.name() : id));
            row.detail.setText(e != null ? id + "  ·  " + Fmt.value(e) + " " + Fmt.unit(e) : id);
            row.up.setVisibility(arrange ? View.VISIBLE : View.GONE);
            row.down.setVisibility(arrange ? View.VISIBLE : View.GONE);
            row.remove.setVisibility(arrange ? View.VISIBLE : View.GONE);
            row.up.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { move(id, -1); }
            });
            row.down.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { move(id, 1); }
            });
            row.remove.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    selected.remove(id);
                    refresh();
                }
            });
            return row.root;
        }
    }

    private final class Row {
        final LinearLayout root;
        final CheckBox check;
        final TextView name, detail;
        final Button up, down, remove;

        Row() {
            Activity c = EntityPickerActivity.this;
            root = new LinearLayout(c);
            root.setOrientation(LinearLayout.HORIZONTAL);
            root.setGravity(Gravity.CENTER_VERTICAL);
            int p = Ui.dp(c, 6);
            root.setPadding(p, p, p, p);
            root.setMinimumHeight(Ui.dp(c, 56));
            root.setTag(this);

            check = new CheckBox(c);
            check.setFocusable(false);
            check.setClickable(false);
            root.addView(check);

            LinearLayout texts = new LinearLayout(c);
            texts.setOrientation(LinearLayout.VERTICAL);
            name = Ui.text(c, "", 18, true);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            detail = Ui.text(c, "", 13, false);
            detail.setTextColor(0xFF333333);
            detail.setSingleLine(true);
            detail.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(name);
            texts.addView(detail);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            tlp.leftMargin = Ui.dp(c, 6);
            root.addView(texts, tlp);

            up = small(c, "Up");
            down = small(c, "Down");
            remove = small(c, "X");
            root.addView(up);
            root.addView(down);
            root.addView(remove);
        }

        private Button small(Activity c, String label) {
            Button b = Ui.button(c, label);
            b.setFocusable(false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(c, 70), Ui.dp(c, 48));
            lp.leftMargin = Ui.dp(c, 6);
            b.setLayoutParams(lp);
            return b;
        }
    }
}
