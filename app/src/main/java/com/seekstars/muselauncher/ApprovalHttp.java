package com.seekstars.muselauncher;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import okhttp3.Authenticator;
import okhttp3.Call;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSink;

/** One build-configured HTTPS origin. No WebView, global cookies, redirects or replay of a POST. */
final class ApprovalHttp {
    private static final int MAX_RESPONSE = 256 * 1024;
    private final OkHttpClient http;
    private final HttpUrl base;

    ApprovalHttp(String baseUrl, OkHttpClient client) {
        base = HttpUrl.get(baseUrl);
        if (!valid(base) || !base.encodedPath().endsWith("/")) {
            throw new IllegalArgumentException("Invalid approval service URL");
        }
        http = client.newBuilder().cookieJar(CookieJar.NO_COOKIES).cache(null)
                .authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                .callTimeout(7, TimeUnit.SECONDS).build();
    }

    private static boolean valid(HttpUrl url) {
        return url != null && url.isHttps() && url.username().isEmpty() && url.password().isEmpty()
                && url.query() == null && url.fragment() == null;
    }

    String verificationUri(String value) throws IOException {
        HttpUrl uri = HttpUrl.parse(value);
        if (!valid(uri) || !uri.host().equals(base.host()) || uri.port() != base.port()
                || !uri.toString().equals(value)) throw new IOException("Invalid device verification URL");
        return uri.toString();
    }

    Call post(String path, RequestBody body, String bearer) {
        Request.Builder request = new Request.Builder().url(base.newBuilder().addPathSegments(path).build())
                .header("Accept", "application/json").header("Cache-Control", "no-store");
        if (bearer != null) request.header("Authorization", "Bearer " + bearer);
        // Even a 503 with Retry-After: 0 must not cause a second decision.
        return http.newCall(request.post(new RequestBody() {
            @Override public MediaType contentType() { return body.contentType(); }
            @Override public long contentLength() throws IOException { return body.contentLength(); }
            @Override public boolean isOneShot() { return true; }
            @Override public void writeTo(BufferedSink sink) throws IOException { body.writeTo(sink); }
        }).build());
    }

    static JSONObject read(Response response) throws IOException {
        ResponseBody body = response.body();
        if (body == null || body.contentLength() > MAX_RESPONSE || body.source().request(MAX_RESPONSE + 1L)) {
            throw new IOException("Invalid approval response size");
        }
        try {
            JSONTokener json = new JSONTokener(body.source().readString(StandardCharsets.UTF_8));
            if (json.nextValue() instanceof JSONObject object && json.nextClean() == 0) return object;
        } catch (JSONException invalid) {
            // Parser exceptions may include the token response. Do not propagate their text.
        }
        throw new IOException("Invalid approval response");
    }
}
