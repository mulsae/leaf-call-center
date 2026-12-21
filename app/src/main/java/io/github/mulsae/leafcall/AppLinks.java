// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

final class AppLinks {
    private final Context context;

    AppLinks(Context context) {
        this.context = context;
    }

    boolean installed(Contact.Provider provider) {
        return context.getPackageManager().getLaunchIntentForPackage(provider.appId) != null;
    }

    boolean openNative(Contact contact, boolean routeToBot) {
        if (routeToBot && !contact.botId.isEmpty()) {
            Uri link = new Uri.Builder().scheme("grokbot").authority("app")
                    .appendPath("v1").appendPath("agent")
                    .appendQueryParameter("id", contact.botId).build();
            return open(new Intent(Intent.ACTION_VIEW, link).setPackage(contact.provider.appId));
        }
        return open(context.getPackageManager().getLaunchIntentForPackage(contact.provider.appId));
    }

    boolean openWeb(Contact.Provider provider) {
        if (provider.web.isEmpty()) {
            return false;
        }
        Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(provider.web));
        // A browser can handle the link with or without app-link support.
        return open(view);
    }

    boolean store(Contact.Provider provider) {
        return open(new Intent(Intent.ACTION_VIEW,
                Uri.parse("market://details?id=" + provider.appId)).setPackage("com.android.vending"))
                || open(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://play.google.com/store/apps/details?id=" + provider.appId)));
    }

    private boolean open(Intent intent) {
        if (intent == null) {
            return false;
        }
        try {
            context.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException unableToOpen) {
            return false;
        }
    }
}
