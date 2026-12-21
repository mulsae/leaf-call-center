// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall;

import java.net.URI;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

final class Contact {
    enum Provider {
        BOT("ai.x.grok.bot", "", "Grok Bot", "G",
                "Start voice chat | 음성 채팅 시작 | 음성 대화 시작", "Hang up | 통화 끊기 | 통화 종료"),
        DOT("com.openai.chatgpt", "", "ChatGPT Dot", "D",
                "Call your dot | Call dot | 닷에 전화 | 닷 통화", "End call | Hang up | 통화 종료 | 통화 끊기"),
        DUET("com.anthropic.aibo", "https://claude.ai/duet", "Claude Duet", "C", "", ""),
        CHATGPT("com.openai.chatgpt", "https://chatgpt.com/", "ChatGPT", "O",
                "Start voice mode | Voice mode | Start voice conversation | 음성 모드 | 음성 대화 시작",
                "End voice conversation | End voice mode | 음성 대화 종료 | 음성 모드 종료"),
        GROK("ai.x.grok", "https://grok.com/", "Grok", "G",
                "Start voice mode | Voice mode | 음성 모드 | 음성 모드 시작",
                "End voice mode | End voice session | End call | 음성 모드 종료 | 통화 종료"),
        CLAUDE("com.anthropic.claude", "https://claude.ai/", "Claude", "C",
                "Start voice mode | Voice mode | 음성 모드 | 음성 대화 시작",
                "End voice mode | End voice conversation | 음성 모드 종료 | 음성 대화 종료");

        final String appId;
        final String web;
        final String title;
        final String mark;
        final String start;
        final String end;

        Provider(String appId, String web, String title, String mark, String start, String end) {
            this.appId = appId;
            this.web = web;
            this.title = title;
            this.mark = mark;
            this.start = start;
            this.end = end;
        }
    }

    private static final Pattern BOT_ID = Pattern.compile("[a-zA-Z0-9_-]{1,128}");
    private static final Set<String> BOT_LINK_HOSTS = new HashSet<>(
            Arrays.asList("x.ai", "grok.com", "grok.bot", "www.grok.com", "www.x.ai"));

    final String key;
    final Provider provider;
    final String name;
    final String botId;
    final String anchor;

    Contact(String key, Provider provider, String name, String botId, String anchor) {
        this.key = key;
        this.provider = provider;
        this.name = name;
        this.botId = botId;
        this.anchor = anchor;
    }

    static String botId(String input) {
        String value = input.trim();
        if (BOT_ID.matcher(value).matches()) {
            return value;
        }
        URI uri = URI.create(value);
        String host = uri.getHost();
        if ("grokbot".equals(uri.getScheme()) && "app".equals(host)
                && ("/v1/agent".equals(uri.getPath()) || "/v1/prompt".equals(uri.getPath()))
                && uri.getRawQuery() != null) {
            for (String entry : uri.getRawQuery().split("&")) {
                if (entry.startsWith("id=") && BOT_ID.matcher(entry.substring(3)).matches()) {
                    return entry.substring(3);
                }
            }
        }
        if ("https".equals(uri.getScheme()) && host != null
                && BOT_LINK_HOSTS.contains(host.toLowerCase(Locale.ROOT)) && uri.getUserInfo() == null) {
            String path = uri.getRawPath();
            if (path != null && path.matches("/(?:[^/]+/)+[a-zA-Z0-9_-]{1,128}/?")) {
                String withoutTrailingSlash = path.replaceFirst("/$", "");
                return withoutTrailingSlash.substring(withoutTrailingSlash.lastIndexOf('/') + 1);
            }
        }
        throw new IllegalArgumentException("Grok Bot ID 또는 공식 봇 링크를 입력하세요.");
    }
}
