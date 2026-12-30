package com.seekstars.muselauncher;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** One local, manual handoff. Task and destination references stay out of the attachment. */
final class SharedHandoff {
    static final class Target {
        final String workspaceId;
        final long accountId;
        final String chatUrl;
        final String pageUrl;
        final Object view;
        final long generation;

        Target(String workspaceId, long accountId, String url, Object view, long generation) {
            this.workspaceId = workspaceId;
            this.accountId = accountId;
            this.chatUrl = conversationUrl(url);
            this.pageUrl = url;
            this.view = view;
            this.generation = generation;
        }

        boolean samePage(long activeAccount, String url, Object activeView, long epoch) {
            return view != null && view == activeView && accountId > 0 && accountId == activeAccount
                    && generation == epoch && pageUrl != null && pageUrl.equals(url);
        }

        boolean matches(String activeWorkspace, long activeAccount, String url, Object activeView, long epoch) {
            return samePage(activeAccount, url, activeView, epoch)
                    && workspaceId != null && workspaceId.equals(activeWorkspace)
                    && !chatUrl.isEmpty();
        }

        // A landing page, login page or new-chat draft does not identify a conversation.
        static String conversationUrl(String url) {
            if (!MuseUrlHelper.isMusePage(url)) return "";
            URI uri = URI.create(url.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getUserInfo() != null
                    || (uri.getPort() != -1 && uri.getPort() != 443)) return "";
            String normalized = TaskBoardStore.normalizeChatUrl(url);
            String path = URI.create(normalized).getRawPath();
            if (path == null || !path.matches("/(thread|chat|space)/[A-Za-z0-9_-]+")
                    || path.toLowerCase(java.util.Locale.ROOT).endsWith("/new")) return "";
            return normalized;
        }
    }

    final String batchId;
    // A recovered batch must not reuse or discard a previous attempt's FileProvider URI.
    final String stageId = UUID.randomUUID().toString();
    final Target target;
    final List<SharedSpaceStore.ArtifactItem> items;
    final String sourceTaskKey;
    private final Map<String, byte[]> digests;

    SharedHandoff(Target target, List<SharedSpaceStore.ArtifactItem> items, String sourceTaskKey) {
        this(target, items, sourceTaskKey, UUID.randomUUID().toString(), Collections.emptyMap());
    }

    static SharedHandoff restore(Target target, List<SharedSpaceStore.ArtifactItem> items,
                                 String sourceTaskKey, String batchId, Map<String, byte[]> digests) {
        return new SharedHandoff(target, items, sourceTaskKey, batchId, digests);
    }

    private SharedHandoff(Target target, List<SharedSpaceStore.ArtifactItem> items, String sourceTaskKey,
                          String batchId, Map<String, byte[]> digests) {
        this.batchId = batchId;
        this.digests = digests;
        this.target = target;
        this.items = Collections.unmodifiableList(new ArrayList<>(items));
        this.sourceTaskKey = sourceTaskKey;
    }

    SharedHandoff reviewed(Map<String, byte[]> hashes) {
        Map<String, byte[]> copy = new java.util.HashMap<>();
        for (SharedSpaceStore.ArtifactItem item : items) {
            byte[] hash = hashes.get(item.id);
            if (hash == null) throw new IllegalArgumentException("Missing reviewed digest for " + item.fileName);
            copy.put(item.id, hash.clone());
        }
        return new SharedHandoff(target, items, sourceTaskKey, batchId, copy);
    }

    SharedHandoff withSourceTask(String key) {
        return new SharedHandoff(target, items, key, batchId, digests);
    }

    byte[] digestFor(String id) {
        byte[] value = digests.get(id);
        return value == null ? null : value.clone();
    }

    /** Only a matching, unexpired chooser may claim the drawer selection, once. */
    static final class Pending {
        private SharedHandoff request;
        private long deadline;

        boolean arm(SharedHandoff next, long now, long expiresAt) {
            if (waiting() || now >= expiresAt || next.items.isEmpty() || next.target.chatUrl.isEmpty()
                    || next.digests.size() != next.items.size()) return false;
            request = next;
            deadline = expiresAt;
            return true;
        }

        boolean waiting() {
            return request != null;
        }

        SharedHandoff expire(long now) {
            return now >= deadline ? clear() : null;
        }

        SharedHandoff clear() {
            SharedHandoff previous = request;
            request = null;
            return previous;
        }

        boolean cancel(SharedHandoff expected) {
            if (request == null || request != expected) return false;
            request = null;
            return true;
        }

        SharedHandoff take(long now, Target current) {
            SharedHandoff selection = request;
            if (selection == null || current == null || now >= deadline) return null;
            return selection.target.matches(current.workspaceId, current.accountId, current.pageUrl,
                    current.view, current.generation) ? clear() : null;
        }
    }
}
