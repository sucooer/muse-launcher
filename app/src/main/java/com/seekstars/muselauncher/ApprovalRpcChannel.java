package com.seekstars.muselauncher;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.RequestBody;
import okhttp3.Response;

/** One in-flight request per owner. This endpoint is not a general-purpose RPC bridge. */
final class ApprovalRpcChannel implements NativeApprovalClient.Channel {
    private final ApprovalHttp http;
    private final String target;
    private final Supplier<String> liveToken;
    private final Runnable revoke;
    private final Consumer<Runnable> post;
    private Call active;
    private boolean closed;

    ApprovalRpcChannel(ApprovalHttp http, String target, Supplier<String> liveToken, Runnable revoke,
                       Consumer<Runnable> post) {
        this.http = http;
        this.target = target;
        this.liveToken = liveToken;
        this.revoke = revoke;
        this.post = post;
    }

    @Override public void request(String method, JSONObject params, String expectedTarget,
                                  Consumer<NativeApprovalClient.Reply> result) {
        boolean read = "egress.approvals".equals(method) && params != null && params.length() == 0;
        boolean write = "egress.approval.decide".equals(method) && params != null
                && NativeApprovalPolicy.isOneTimePayload(params);
        String token = liveToken.get();
        if (closed || active != null || token == null || !target.equals(expectedTarget) || !(read || write)) {
            throw new IllegalStateException("Invalid approval request");
        }
        String id = UUID.randomUUID().toString();
        try {
            JSONObject request = new JSONObject().put("jsonrpc", "2.0").put("id", id).put("target_key", target)
                    .put("method", method).put("params", params);
            active = http.post("rpc", RequestBody.create(request.toString(), MediaType.get("application/json")), token);
        } catch (JSONException invalid) {
            throw new IllegalArgumentException("Invalid approval payload");
        }
        active.enqueue(new Callback() {
            @Override public void onFailure(Call call, IOException error) { finish(call, null, false); }

            @Override public void onResponse(Call call, Response response) {
                NativeApprovalClient.Reply reply = null;
                try (response) {
                    if (response.code() == 200) {
                        JSONObject json = ApprovalHttp.read(response);
                        JSONObject body = json.optJSONObject("result");
                        if ("2.0".equals(json.opt("jsonrpc")) && id.equals(json.opt("id"))
                                && target.equals(json.opt("target_key")) && !json.has("error") && body != null) {
                            reply = new NativeApprovalClient.Reply(target, body);
                        }
                    }
                } catch (IOException ignored) {
                    // A malformed or lost response cannot release a claimed decision.
                }
                finish(call, reply, response.code() == 401 || response.code() == 403);
            }

            private void finish(Call call, NativeApprovalClient.Reply reply, boolean denied) {
                post.accept(() -> {
                    // Revoking the ticket also closes this channel. Remember the live request
                    // first so the scheduler observes a denial without waiting for its deadline.
                    boolean current = !closed && active == call;
                    if (denied) revoke.run();
                    if (!current) return;
                    active = null;
                    result.accept(denied || liveToken.get() == null ? null : reply);
                });
            }
        });
    }

    @Override public void close() {
        closed = true;
        if (active != null) active.cancel();
        active = null;
    }
}
