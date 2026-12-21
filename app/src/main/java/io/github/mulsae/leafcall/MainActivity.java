// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class MainActivity extends Activity {
    private static final int INK = 0xff141414;
    private static final int MUTED = 0xff484848;
    private static final int SURFACE = 0xfff3f3f3;
    private static final int PAPER = Color.WHITE;
    private ContactStore store;
    private AppLinks links;
    private ScrollView scroll;
    private FrameLayout page;
    private boolean twoColumns;

    @SuppressWarnings("deprecation") // Needed for the native View layout on Android 11–14.
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new ContactStore(this);
        links = new AppLinks(this);
        page = new FrameLayout(this);
        page.setBackgroundColor(PAPER);
        setContentView(page);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            page.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
            page.requestApplyInsets();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        CallAccessibilityService.cancel();
        render();
    }

    private void render() {
        int previousOffset = scroll == null ? 0 : scroll.getScrollY();
        int width = getResources().getConfiguration().screenWidthDp;
        twoColumns = width >= 342 && getResources().getConfiguration().fontScale <= 1.25f;
        page.removeAllViews();
        scroll = new ScrollView(this);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setVerticalScrollBarEnabled(false);
        page.addView(scroll);

        FrameLayout centered = new FrameLayout(this);
        scroll.addView(centered);
        LinearLayout content = column();
        content.setPadding(dp(22), dp(20), dp(22), dp(24));
        centered.addView(content, new FrameLayout.LayoutParams(
                width > 650 ? dp(650) : FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        content.addView(header());
        Contact recent = store.recent();
        if (recent != null && links.installed(recent.provider)) {
            gap(content, 18);
            content.addView(recentPanel(recent));
        }

        List<View> bots = new ArrayList<>();
        List<View> assistants = new ArrayList<>();
        List<View> chats = new ArrayList<>();
        for (Contact contact : store.contacts()) {
            switch (contact.provider) {
                case BOT:
                    bots.add(contactCard(contact));
                    break;
                case DOT:
                case DUET:
                    assistants.add(contactCard(contact));
                    break;
                default:
                    chats.add(contactCard(contact));
            }
        }
        bots.add(card("+", "봇 추가", "내 Grok Bot 연결", () -> editBot(null)));
        section(content, "Grok Bot", bots);
        section(content, "개인 에이전트", assistants);
        section(content, "일반 음성 대화", chats);
        scroll.post(() -> scroll.scrollTo(0, previousOffset));
    }

    private View header() {
        LinearLayout row = row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        icon.setImageResource(io.github.mulsae.leafcall.R.drawable.ic_leafcall);
        LinearLayout.LayoutParams iconPosition = new LinearLayout.LayoutParams(dp(38), dp(38));
        iconPosition.setMarginEnd(dp(9));
        row.addView(icon, iconPosition);
        TextView title = label("Leaf Call Center", 23, INK, true);
        title.setAccessibilityHeading(true);
        row.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(action("설정", false, this::settings));
        return row;
    }

    private void section(LinearLayout parent, String title, List<View> items) {
        gap(parent, 22);
        TextView heading = label(title, 18, INK, true);
        heading.setAccessibilityHeading(true);
        parent.addView(heading);
        for (int i = 0; i < items.size();) {
            gap(parent, 8);
            LinearLayout row = row();
            View first = items.get(i++);
            row.addView(first, new LinearLayout.LayoutParams(0, -1, 1));
            if (twoColumns) {
                View second = i < items.size() ? items.get(i++) : new View(this);
                LinearLayout.LayoutParams position = new LinearLayout.LayoutParams(0, -1, 1);
                position.setMarginStart(dp(8));
                row.addView(second, position);
            }
            parent.addView(row);
        }
    }

    private View recentPanel(Contact contact) {
        LinearLayout panel = column();
        panel.setBackground(box(INK, INK, 0, 14));
        panel.setPadding(dp(14), dp(12), dp(14), dp(12));
        panel.addView(label("최근에 연 앱", 13, Color.WHITE, false));
        gap(panel, 1);
        panel.addView(label(contact.name, 19, PAPER, true));
        gap(panel, 7);
        LinearLayout actions = row();
        actions.addView(action("돌아가기", true, () -> launch(contact, false)));
        if (contact.provider != Contact.Provider.DUET && CallAccessibilityService.ready()
                && !store.rule(contact.provider, "end", contact.provider.end).trim().isEmpty()) {
            View end = action("끊기", true, () -> endCall(contact));
            LinearLayout.LayoutParams position = new LinearLayout.LayoutParams(-2, -2);
            position.setMarginStart(dp(8));
            actions.addView(end, position);
        }
        panel.addView(actions);
        return panel;
    }

    private View contactCard(Contact contact) {
        Contact.Provider provider = contact.provider;
        String detail;
        if (!links.installed(provider)) {
            detail = provider.web.isEmpty() ? "Play 스토어" : "웹에서 열기";
        } else if (provider == Contact.Provider.DUET) {
            detail = "Duet 열기";
        } else if (canStart(contact) && CallAccessibilityService.ready()) {
            detail = "통화 시작";
        } else {
            switch (provider) {
                case BOT:
                    detail = contact.botId.isEmpty() ? "봇 목록 열기" : "봇 채팅 열기";
                    break;
                case DOT:
                    detail = "앱에서 Dot 열기";
                    break;
                default:
                    detail = "앱에서 음성 모드 열기";
            }
        }
        View card = card(provider.mark, contact.name, detail, () -> launch(contact, true));
        if (!contact.botId.isEmpty()) {
            card.setOnLongClickListener(view -> {
                editBot(contact);
                return true;
            });
        }
        return card;
    }

    private boolean canStart(Contact contact) {
        Contact.Provider provider = contact.provider;
        return provider != Contact.Provider.DUET
                && !store.rule(provider, "start", provider.start).trim().isEmpty()
                && ((provider != Contact.Provider.BOT && provider != Contact.Provider.DOT)
                    || !anchor(contact).trim().isEmpty());
    }

    private String anchor(Contact contact) {
        return contact.botId.isEmpty() ? store.rule(contact.provider, "anchor", "") : contact.anchor;
    }

    private void launch(Contact contact, boolean startCall) {
        CallAccessibilityService.cancel();
        if (!links.installed(contact.provider)) {
            if (!links.openWeb(contact.provider) && !links.store(contact.provider)) {
                toast("이 기기에서 브라우저나 Play 스토어를 열 수 없어요.");
            }
            return;
        }
        boolean routeToBot = startCall && !contact.botId.isEmpty();
        if (!links.openNative(contact, routeToBot)) {
            if (!routeToBot || !links.openNative(contact, false)) {
                toast("공식 앱을 열 수 없어요.");
                return;
            }
            toast("봇 링크를 열 수 없어요. Grok Bot에서 봇을 선택하세요.");
            startCall = false;
        }
        store.setRecent(contact);
        if (startCall && canStart(contact)) {
            Contact.Provider provider = contact.provider;
            String navigation = contact.botId.isEmpty() ? store.rule(provider, "nav", "") : "";
            CallAccessibilityService.request(provider.appId, store.rule(provider, "start", provider.start),
                    navigation, anchor(contact), false);
        }
    }

    private void endCall(Contact contact) {
        CallAccessibilityService.cancel();
        Contact.Provider provider = contact.provider;
        if (!links.openNative(contact, false)) {
            toast("공식 앱을 열 수 없어요.");
            return;
        }
        if (!CallAccessibilityService.ready()) {
            toast("공식 앱에서 끊기 버튼을 눌러 주세요.");
            return;
        }
        CallAccessibilityService.request(provider.appId, store.rule(provider, "end", provider.end),
                "", "", true);
    }

    private View card(String mark, String name, String detail, Runnable click) {
        LinearLayout tile = column();
        tile.setMinimumHeight(dp(115));
        tile.setPadding(dp(13), dp(10), dp(13), dp(10));
        tile.setBackground(selectable(PAPER, SURFACE, INK, 1, 12));
        TextView badge = label(mark, 17, INK, true);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(box(PAPER, INK, 1, 7));
        tile.addView(badge, new LinearLayout.LayoutParams(dp(34), dp(31)));
        gap(tile, 6);
        tile.addView(label(name, 17, INK, true));
        tile.addView(label(detail, 13, MUTED, false));
        tile.setContentDescription(name + ", " + detail);
        tile.setFocusable(true);
        tile.setOnClickListener(view -> click.run());
        for (int i = 0; i < tile.getChildCount(); i++) {
            tile.getChildAt(i).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        return tile;
    }

    private void settings() {
        String status = CallAccessibilityService.ready() ? "연결됨" : "꺼짐";
        String[] choices = {"접근성 설정 · " + status, "통화 버튼 이름 편집", "Grok Bot 연락처 편집", "전자잉크 설정 안내"};
        new AlertDialog.Builder(this).setTitle("설정").setItems(choices, (dialog, selected) -> {
            switch (selected) {
                case 0:
                    accessibilityInfo();
                    break;
                case 1:
                    chooseProvider();
                    break;
                case 2:
                    chooseBot();
                    break;
                default:
                    new AlertDialog.Builder(this).setTitle("전자잉크 설정")
                            .setMessage("Grok Bot·ChatGPT를 연 뒤 BOOX 제어 센터의 E Ink Center → 앱 최적화에서 글자 굵기, 배경 밝기, 새로 고침 모드를 앱별로 설정하세요. Leaf Call Center는 일반 모드에서 보기 좋게 구성했어요.")
                            .setPositiveButton("닫기", null).show();
            }
        }).show();
    }

    private void accessibilityInfo() {
        new AlertDialog.Builder(this).setTitle("통화 버튼 연결")
                .setMessage("항목의 통화 시작이나 끊기를 누르면, 해당 공식 앱에서 설정한 버튼 이름이 정확히 한 번 일치할 때 대신 누릅니다. 이 앱은 화면 내용과 음성을 저장하거나 전송하지 않습니다. 이 기능을 끈 상태에서도 앱과 봇 목록을 열 수 있어요.")
                .setNegativeButton("닫기", null)
                .setPositiveButton("Android 설정 열기", (dialog, which) ->
                        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))).show();
    }

    private void chooseProvider() {
        List<Contact.Provider> providers = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (Contact.Provider provider : Contact.Provider.values()) {
            if (provider != Contact.Provider.DUET) {
                providers.add(provider);
                names.add(provider.title);
            }
        }
        new AlertDialog.Builder(this).setTitle("통화 버튼 이름 편집")
                .setItems(names.toArray(new String[0]), (dialog, index) -> editRules(providers.get(index)))
                .show();
    }

    private void editRules(Contact.Provider provider) {
        LinearLayout form = form();
        form.addView(label("버튼에 표시되는 글자, 접근성 이름 또는 ID를 입력하세요. 여러 이름은 | 로 나눕니다.",
                14, MUTED, false));
        EditText start = field(form, "시작 버튼", store.rule(provider, "start", provider.start), 400);
        EditText end = field(form, "끊기 버튼", store.rule(provider, "end", provider.end), 400);
        EditText nav = field(form, "먼저 누를 탭 또는 버튼 · 선택", store.rule(provider, "nav", ""), 120);
        String anchorLabel = provider == Contact.Provider.BOT ? "기본 봇 화면 이름 · 시작 시 필수"
                : provider == Contact.Provider.DOT ? "Dot 화면 이름 · 시작 시 필수" : "화면 확인 이름 · 선택";
        EditText anchor = field(form, anchorLabel, store.rule(provider, "anchor", ""), 120);
        new AlertDialog.Builder(this).setTitle(provider.title + " 통화 버튼").setView(wrap(form))
                .setNegativeButton("취소", null)
                .setPositiveButton("저장", (dialog, which) -> {
                    store.saveRules(provider, value(start), value(end), value(nav), value(anchor));
                    render();
                }).show();
    }

    private void chooseBot() {
        List<Contact> bots = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (Contact contact : store.contacts()) {
            if (!contact.botId.isEmpty()) {
                bots.add(contact);
                names.add(contact.name);
            }
        }
        names.add("새 Grok Bot 추가");
        new AlertDialog.Builder(this).setTitle("Grok Bot 연락처")
                .setItems(names.toArray(new String[0]),
                        (dialog, index) -> editBot(index < bots.size() ? bots.get(index) : null)).show();
    }

    private void editBot(Contact existing) {
        LinearLayout form = form();
        form.addView(label("공식 Grok Bot에서 봇 이름을 눌러 공유 → 링크 복사로 가져오세요.",
                14, MUTED, false));
        EditText name = field(form, "표시 이름", existing == null ? "" : existing.name, 45);
        EditText link = field(form, "봇 ID 또는 공식 봇 링크", existing == null ? "" : existing.botId, 512);
        EditText anchor = field(form, "공식 채팅 상단 이름 · 자동 시작에 사용",
                existing == null ? "" : existing.anchor, 120);
        form.addView(label("화면 이름을 비워 두면 채팅만 엽니다.", 13, MUTED, false));
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(existing == null ? "Grok Bot 추가" : "Grok Bot 편집")
                .setView(wrap(form)).setNegativeButton("취소", null).setPositiveButton("저장", null);
        if (existing != null) {
            builder.setNeutralButton("삭제", (dialog, button) ->
                    new AlertDialog.Builder(this).setMessage(existing.name + " 바로가기를 삭제할까요?")
                            .setNegativeButton("취소", null).setPositiveButton("삭제", (confirm, which) -> {
                                store.saveBot(null, existing.key);
                                render();
                            }).show());
        }
        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(listener -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(view -> {
                    if (value(name).isEmpty()) {
                        name.setError("이름을 입력하세요.");
                        return;
                    }
                    String id;
                    try {
                        id = Contact.botId(value(link));
                    } catch (IllegalArgumentException invalid) {
                        link.setError("봇 ID 또는 공식 봇 링크를 입력하세요.");
                        return;
                    }
                    String key = existing == null ? UUID.randomUUID().toString() : existing.key;
                    store.saveBot(new Contact(key, Contact.Provider.BOT, value(name), id, value(anchor)), key);
                    dialog.dismiss();
                    render();
                }));
        dialog.show();
    }

    private EditText field(LinearLayout form, String title, String value, int length) {
        gap(form, 10);
        TextView caption = label(title, 14, INK, true);
        EditText edit = new EditText(this);
        edit.setId(View.generateViewId());
        caption.setLabelFor(edit.getId());
        form.addView(caption);
        edit.setSingleLine();
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setTextSize(16);
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(length)});
        edit.setText(value);
        edit.setSelectAllOnFocus(true);
        form.addView(edit);
        return edit;
    }

    private String value(EditText edit) {
        return edit.getText().toString().trim();
    }

    private LinearLayout form() {
        LinearLayout form = column();
        form.setPadding(dp(22), dp(8), dp(22), dp(8));
        return form;
    }

    private ScrollView wrap(LinearLayout form) {
        ScrollView view = new ScrollView(this);
        view.addView(form);
        return view;
    }

    private TextView action(String text, boolean dark, Runnable click) {
        int foreground = dark ? PAPER : INK;
        TextView button = label(text, 14, foreground, true);
        button.setPadding(dp(12), dp(5), dp(12), dp(5));
        button.setMinHeight(dp(48));
        button.setGravity(Gravity.CENTER);
        button.setBackground(selectable(dark ? INK : PAPER, dark ? MUTED : SURFACE, foreground, 1, 8));
        button.setFocusable(true);
        button.setOnClickListener(view -> click.run());
        return button;
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextColor(color);
        label.setTextSize(size);
        if (bold) {
            label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        }
        return label;
    }

    private GradientDrawable box(int fill, int stroke, int weight, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(fill);
        background.setCornerRadius(dp(radius));
        background.setStroke(dp(weight), stroke);
        return background;
    }

    private GradientDrawable selectable(int normal, int active, int border, int weight, int radius) {
        GradientDrawable background = box(normal, border, weight, radius);
        background.setColor(new ColorStateList(new int[][] {
                {android.R.attr.state_pressed}, {android.R.attr.state_focused}, {}
        }, new int[] {active, active, normal}));
        return background;
    }

    private LinearLayout row() {
        return new LinearLayout(this);
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private void gap(LinearLayout column, int amount) {
        column.addView(new View(this), new LinearLayout.LayoutParams(1, dp(amount)));
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
