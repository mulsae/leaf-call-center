// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

final class ContactStore {
    private final SharedPreferences prefs;

    ContactStore(Context context) {
        prefs = context.getSharedPreferences("contacts", Context.MODE_PRIVATE);
    }

    List<Contact> contacts() {
        List<Contact> contacts = new ArrayList<>();
        contacts.add(new Contact("primary", Contact.Provider.BOT, "Grok Bot", "", ""));
        try {
            JSONArray saved = new JSONArray(prefs.getString("bots", "[]"));
            for (int i = 0; i < saved.length(); i++) {
                JSONObject row = saved.optJSONObject(i);
                if (row == null || row.optString("id").isEmpty()) {
                    continue;
                }
                contacts.add(new Contact(row.getString("key"), Contact.Provider.BOT,
                        row.getString("name"), row.getString("id"), row.optString("anchor")));
            }
        } catch (JSONException invalidSavedContact) {
            // Built-in entries remain usable if the local configuration cannot be read.
        }
        for (Contact.Provider provider : Contact.Provider.values()) {
            if (provider != Contact.Provider.BOT) {
                contacts.add(new Contact(provider.name(), provider, provider.title, "", ""));
            }
        }
        return contacts;
    }

    void saveBot(Contact replacement, String key) {
        JSONArray saved = new JSONArray();
        try {
            for (Contact contact : contacts()) {
                if (!contact.botId.isEmpty() && !contact.key.equals(key)) {
                    saved.put(toJson(contact));
                } else if (contact.key.equals(key) && replacement != null) {
                    saved.put(toJson(replacement));
                    replacement = null;
                }
            }
            if (replacement != null) {
                saved.put(toJson(replacement));
            }
        } catch (JSONException serializationError) {
            throw new IllegalStateException(serializationError);
        }
        prefs.edit().putString("bots", saved.toString()).apply();
    }

    private JSONObject toJson(Contact contact) throws JSONException {
        return new JSONObject().put("key", contact.key).put("name", contact.name)
                .put("id", contact.botId).put("anchor", contact.anchor);
    }

    Contact recent() {
        String key = prefs.getString("recent", "");
        for (Contact contact : contacts()) {
            if (contact.key.equals(key)) {
                return contact;
            }
        }
        return null;
    }

    void setRecent(Contact contact) {
        prefs.edit().putString("recent", contact.key).apply();
    }

    String rule(Contact.Provider provider, String field, String fallback) {
        return prefs.getString(provider.name() + "." + field, fallback);
    }

    void saveRules(Contact.Provider provider, String start, String end, String navigation, String anchor) {
        prefs.edit().putString(provider.name() + ".start", start)
                .putString(provider.name() + ".end", end)
                .putString(provider.name() + ".nav", navigation)
                .putString(provider.name() + ".anchor", anchor).apply();
    }
}
