package name.krot.adbsshtunnel;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Loopback JSON control API. Pure Java: Android state is supplied by a Backend. */
public final class ControlApi {

    public interface Backend {
        default boolean statusOnly() { return false; }
        default boolean recoveryOnly() { return false; }
        default Map<String,Object> vpnStatus() throws ApiException {
            throw new ApiException(409, "vpn_inactive", "No active VPN listener");
        }
        Map<String,Object> status() throws ApiException;
        Map<String,Object> tunnel() throws ApiException;
        Map<String,Object> setTunnel(boolean enabled) throws ApiException;
        Map<String,Object> networks() throws ApiException;
        Map<String,Object> network(String kind) throws ApiException;
        Map<String,Object> setNetwork(String kind, String mode, List<String> allow, List<String> deny) throws ApiException;
        Map<String,Object> networkAction(String kind, String identity, boolean allow) throws ApiException;
        Map<String,Object> keys() throws ApiException;
        Map<String,Object> setKeys(String text) throws ApiException;
        Map<String,Object> usb() throws ApiException;
        Map<String,Object> setUsb(boolean enabled) throws ApiException;
        Map<String,Object> bluetooth() throws ApiException;
        Map<String,Object> setBluetooth(boolean enabled) throws ApiException;
        Map<String,Object> bluetoothPairing() throws ApiException;
        Map<String,Object> adbMode() throws ApiException;
        Map<String,Object> setAdbMode(boolean root) throws ApiException;
        Map<String,Object> diagnostics() throws ApiException;
        Map<String,Object> connection() throws ApiException;
        Map<String,Object> language() throws ApiException;
        Map<String,Object> setLanguage(String tag) throws ApiException;
    }

    public static final class ApiException extends Exception {
        public final int status;
        public final String code;
        public ApiException(int status, String code, String message) { super(message); this.status = status; this.code = code; }
    }

    public static final class Response {
        public final int status;
        public final String body;
        public Response(int status, String body) { this.status = status; this.body = body; }
    }

    public static final int MAX_BODY = 65536;
    public static final String VERSION = "1";
    /** Virtual SSH destination that the native server maps to this loopback API. */
    public static final int FORWARD_PORT = 19192;

    private static final Set<String> KINDS = Set.of("wifi", "mobile", "bluetooth");
    private static final Set<String> MODES = Set.of("allowlist", "denylist", "disabled");
    private static final Set<String> LANGUAGES = Set.of("system", "ru", "en");

    private ControlApi() { }

    /** One request; header names are matched case-insensitively. */
    public static Response handle(String method, String target, Map<String,String> headers,
                                  byte[] body, Backend backend, String token) {
        try {
            String verb = method == null ? "" : method.toUpperCase(Locale.ROOT);
            if (!authorized(headers, token)) throw new ApiException(401, "unauthorized", "Bearer token required");
            boolean minimal = "GET".equals(method) && "/v1/vpn/status".equals(target);
            boolean recovery = "GET".equals(method) && "/v1/recovery/status".equals(target);
            boolean physical = backend.recoveryOnly();
            if (physical ? !recovery : backend.statusOnly() ? !minimal : recovery)
                throw new ApiException(403, "status_only", "Use the permitted status route");
            if (body != null && body.length > MAX_BODY)
                throw new ApiException(413, "payload_too_large", "Body is limited to " + MAX_BODY + " bytes");
            if (physical) return ok(Map.of("ssh", "ready", "adb", "unavailable", "reason", "ADB_UNAVAILABLE"));
            if (minimal) return ok(backend.vpnStatus());
            List<String> parts = path(target);
            if (parts.size() < 2 || !"v1".equals(parts.get(0))) throw notFound();
            return dispatch(verb, parts.subList(1, parts.size()), body, backend);
        } catch (ApiException error) {
            return failure(error.status, error.code, error.getMessage());
        } catch (RuntimeException error) {
            return failure(500, "internal", "Internal API error");
        }
    }

    private static boolean authorized(Map<String,String> headers, String token) {
        if (headers == null || token == null || token.isEmpty()) return false;
        String value = null;
        for (Map.Entry<String,String> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase("Authorization")) {
                value = entry.getValue();
                break;
            }
        }
        if (value == null || value.length() < 7 || !value.regionMatches(true, 0, "Bearer ", 0, 7)) return false;
        return ApiToken.matches(token, value.substring(7));
    }

    private static List<String> path(String target) {
        String raw = target == null ? "" : target;
        int query = raw.indexOf('?');
        if (query >= 0) raw = raw.substring(0, query);
        if (!raw.startsWith("/")) return List.of();
        List<String> parts = new ArrayList<>();
        for (String part : raw.split("/")) if (!part.isEmpty()) parts.add(part);
        return parts;
    }

    private static Response dispatch(String method, List<String> parts, byte[] body, Backend backend)
            throws ApiException {
        String head = parts.get(0);
        if (parts.size() == 1) {
            if ("status".equals(head)) return get(method, backend::status);
            if ("tunnel".equals(head)) return getOrPut(method,
                () -> backend.tunnel(),
                () -> {
                    Map<String,Object> json = object(body);
                    return backend.setTunnel(requiredBoolean(json, "enabled"));
                });
            if ("networks".equals(head)) return get(method, backend::networks);
            if ("keys".equals(head)) return getOrPut(method, backend::keys,
                () -> backend.setKeys(requiredString(object(body), "text")));
            if ("usb".equals(head)) return getOrPut(method, backend::usb,
                () -> backend.setUsb(requiredBoolean(object(body), "enabled")));
            if ("bluetooth".equals(head)) return getOrPut(method, backend::bluetooth,
                () -> backend.setBluetooth(requiredBoolean(object(body), "enabled")));
            if ("adb-mode".equals(head)) return getOrPut(method, backend::adbMode,
                () -> backend.setAdbMode(requiredBoolean(object(body), "root")));
            if ("diagnostics".equals(head)) return get(method, backend::diagnostics);
            if ("connection".equals(head)) return get(method, backend::connection);
            if ("language".equals(head)) return getOrPut(method, backend::language,
                () -> {
                    String tag = requiredString(object(body), "tag");
                    if (!LANGUAGES.contains(tag)) throw bad("tag must be system, ru or en");
                    return backend.setLanguage(tag);
                });
            throw notFound();
        }
        if (parts.size() == 2 && "networks".equals(head)) {
            String kind = kind(parts.get(1));
            Response response = getOrPut(method, () -> backend.network(kind),
                () -> {
                    Map<String,Object> json = object(body);
                    String mode = requiredString(json, "mode");
                    if (!MODES.contains(mode)) throw bad("mode must be allowlist, denylist or disabled");
                    return backend.setNetwork(kind, mode, stringList(json.get("allow")), stringList(json.get("deny")));
                });
            return response;
        }
        if (parts.size() == 3 && "networks".equals(head)) {
            String kind = kind(parts.get(1));
            String action = parts.get(2);
            if (!"allow".equals(action) && !"revoke".equals(action)) throw notFound();
            if (!"POST".equals(method)) throw methodNotAllowed();
            Map<String,Object> json = object(body);
            String identity = requiredString(json, "identity");
            if (identity.trim().isEmpty()) throw bad("identity must not be blank");
            return ok(backend.networkAction(kind, identity, "allow".equals(action)));
        }
        if (parts.size() == 2 && "bluetooth".equals(head) && "pairing".equals(parts.get(1))) {
            if (!"POST".equals(method)) throw methodNotAllowed();
            return ok(backend.bluetoothPairing());
        }
        throw notFound();
    }

    private static Response get(String method, Call call) throws ApiException {
        if (!"GET".equals(method)) throw methodNotAllowed();
        return ok(call.run());
    }

    private static Response getOrPut(String method, Call read, Call write) throws ApiException {
        if ("GET".equals(method)) return ok(read.run());
        if ("PUT".equals(method)) return ok(write.run());
        throw methodNotAllowed();
    }

    private interface Call { Map<String,Object> run() throws ApiException; }

    private static String kind(String value) throws ApiException {
        if (!KINDS.contains(value)) throw bad("kind must be wifi, mobile or bluetooth");
        return value;
    }

    private static Map<String,Object> object(byte[] body) throws ApiException {
        if (body == null || body.length == 0) throw bad("JSON body is required");
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(body)).toString();
        } catch (CharacterCodingException error) {
            throw bad("Body must be UTF-8 JSON");
        }
        Object parsed;
        try { parsed = Json.parse(text); }
        catch (RuntimeException error) { throw bad("Invalid JSON: " + error.getMessage()); }
        if (!(parsed instanceof Map)) throw bad("JSON body must be an object");
        @SuppressWarnings("unchecked") Map<String,Object> map = (Map<String,Object>) parsed;
        return map;
    }

    private static String requiredString(Map<String,Object> json, String key) throws ApiException {
        Object value = json.get(key);
        if (!(value instanceof String)) throw bad("Field '" + key + "' must be a string");
        return (String) value;
    }

    private static boolean requiredBoolean(Map<String,Object> json, String key) throws ApiException {
        Object value = json.get(key);
        if (!(value instanceof Boolean)) throw bad("Field '" + key + "' must be a boolean");
        return (Boolean) value;
    }

    private static List<String> stringList(Object value) throws ApiException {
        if (value == null) return List.of();
        if (!(value instanceof List)) throw bad("Network lists must be arrays of strings");
        List<String> result = new ArrayList<>();
        for (Object item : (List<?>) value) {
            if (!(item instanceof String)) throw bad("Network lists must be arrays of strings");
            result.add((String) item);
        }
        return List.copyOf(result);
    }

    private static Response ok(Map<String,Object> data) {
        Map<String,Object> envelope = new LinkedHashMap<>();
        envelope.put("ok", Boolean.TRUE);
        envelope.put("api_version", VERSION);
        envelope.put("data", data == null ? Map.of() : data);
        return new Response(200, Json.write(envelope));
    }

    private static Response failure(int status, String code, String message) {
        Map<String,Object> envelope = new LinkedHashMap<>();
        envelope.put("ok", Boolean.FALSE);
        envelope.put("error", code);
        envelope.put("message", message == null ? "" : message);
        return new Response(status, Json.write(envelope));
    }

    private static ApiException bad(String message) { return new ApiException(400, "bad_request", message); }
    private static ApiException notFound() { return new ApiException(404, "not_found", "Unknown API path"); }
    private static ApiException methodNotAllowed() { return new ApiException(405, "method_not_allowed", "Method is not allowed here"); }
}
