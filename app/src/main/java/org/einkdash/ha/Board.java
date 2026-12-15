package org.einkdash.ha;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * What the dashboard shows: views (pages), each a list of section headings and entities.
 * Built from the user's own entity list (imported HA dashboards are drawn by LovelaceScreen).
 */
final class Board {

    static final class Item {
        final String entity;   // null for a heading
        final String name;     // display-name override ("" = use friendly_name)
        final String heading;  // non-null for a heading; "" = a plain divider between cards

        private Item(String entity, String name, String heading) {
            this.entity = entity;
            this.name = name == null ? "" : name;
            this.heading = heading;
        }

        static Item entity(String id, String name) { return new Item(id, name, null); }
        static Item heading(String text) { return new Item(null, null, text); }
        boolean isHeading() { return heading != null; }
    }

    static final class View {
        final String title;
        final List<Item> items = new ArrayList<Item>();

        View(String title) { this.title = title == null ? "" : title; }

        boolean hasEntities() {
            for (Item i : items) if (!i.isHeading()) return true;
            return false;
        }
    }

    final List<View> views = new ArrayList<View>();

    /** All entity ids in display order, without duplicates. */
    List<String> entityIds() {
        Set<String> s = new LinkedHashSet<String>();
        for (View v : views) for (Item i : v.items) if (!i.isHeading()) s.add(i.entity);
        return new ArrayList<String>(s);
    }

    int entityCount() { return entityIds().size(); }

    static Board fromEntities(List<String> ids) {
        Board b = new Board();
        View v = new View("");
        for (String id : ids) v.items.add(Item.entity(id, null));
        b.views.add(v);
        return b;
    }

    // ------------------------------------------------------------------ cache (stored in prefs)

    String toJson() {
        try {
            JSONArray va = new JSONArray();
            for (View v : views) {
                JSONArray items = new JSONArray();
                for (Item i : v.items) {
                    JSONObject o = new JSONObject();
                    if (i.isHeading()) o.put("h", i.heading);
                    else {
                        o.put("e", i.entity);
                        if (i.name.length() > 0) o.put("n", i.name);
                    }
                    items.put(o);
                }
                JSONObject vo = new JSONObject();
                vo.put("title", v.title);
                vo.put("items", items);
                va.put(vo);
            }
            return new JSONObject().put("views", va).toString();
        } catch (JSONException e) {
            return "";
        }
    }

    /** Returns null if the cache is missing or unreadable. */
    static Board fromJson(String s) {
        if (s == null || s.length() == 0) return null;
        try {
            JSONArray va = new JSONObject(s).getJSONArray("views");
            Board b = new Board();
            for (int i = 0; i < va.length(); i++) {
                JSONObject vo = va.getJSONObject(i);
                View v = new View(vo.optString("title"));
                JSONArray items = vo.getJSONArray("items");
                for (int j = 0; j < items.length(); j++) {
                    JSONObject o = items.getJSONObject(j);
                    if (o.has("h")) v.items.add(Item.heading(o.getString("h")));
                    else v.items.add(Item.entity(o.getString("e"), o.optString("n", "")));
                }
                b.views.add(v);
            }
            return b;
        } catch (JSONException e) {
            return null;
        }
    }
}
