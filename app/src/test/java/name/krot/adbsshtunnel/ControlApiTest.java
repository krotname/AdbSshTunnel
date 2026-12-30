package name.krot.adbsshtunnel;

import static org.junit.Assert.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.Test;

public final class ControlApiTest {
    private static final String TOKEN = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @Test public void t06_t07_t08_t15StatusOnlyCannotReachAnyControlHandler() {
        Fake backend = new Fake();
        backend.restricted = true;
        String route = "/v1/vpn/status";
        assertEquals(401, ControlApi.handle("GET", route, headers("Bearer bad"), null, backend, TOKEN).status);
        for (String path : List.of("/v1/status", "/v1/keys", "/v1/usb", "/v1/tunnel",
                "/v1/adb-mode", "/v1/networks", "/v1/connection", route + "?", route + "/")) {
            assertEquals(403, get(path, backend).status);
            assertEquals(403, send("PUT", path, "{}", backend).status);
        }
        assertEquals(403, send("POST", route, "{}", backend).status);
        assertEquals("", backend.calls);
        ControlApi.Response response = get(route, backend);
        assertEquals(200, response.status);
        assertTrue(response.body.contains("ADB_UNAVAILABLE"));
        assertFalse(response.body.contains(TOKEN));
        assertEquals("", backend.calls);
    }

    private static String get(int port, String route) throws java.io.IOException {
        try (java.net.Socket socket = new java.net.Socket("127.0.0.1", port)) {
            socket.setSoTimeout(3000);
            socket.getOutputStream().write(("GET /v1/" + route + " HTTP/1.1\r\nAuthorization: Bearer "
                    + TOKEN + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test public void t06_t08_t10OnlyNewConnectionsCanUseNewPrivileges() throws Exception {
        Fake limited = new Fake();
        limited.restricted = true;
        try (ControlServer server = new ControlServer()) {
            server.start(0, TOKEN, limited);
            int port = server.localPort();
            String response = get(port, "vpn/status");
            assertTrue(response.startsWith("HTTP/1.1 200 "));
            assertTrue(response.contains("ADB_UNAVAILABLE"));
            assertFalse(response.contains(TOKEN));
            assertTrue(get(port, "status").startsWith("HTTP/1.1 403 "));
            try (java.net.Socket old = new java.net.Socket("127.0.0.1", port)) {
                old.setSoTimeout(3000);
                old.getOutputStream().write("GET /v1/".getBytes(StandardCharsets.US_ASCII));
                server.close();
                try (ControlServer full = new ControlServer()) {
                    full.start(port, TOKEN, new Fake());
                    assertTrue(get(port, "status").startsWith("HTTP/1.1 200 "));
                    try {
                        assertEquals(-1, old.getInputStream().read());
                    } catch (java.net.SocketException reset) {
                        // The kernel can reset an incomplete request instead of returning EOF.
                    }
                }
            }
        }
    }

    @Test public void recoveryStatusIsExactMinimalAndAuthenticated() {
        Fake physical = new Fake();
        physical.restricted = physical.physical = true;
        String route = "/v1/recovery/status";
        assertEquals(401, ControlApi.handle("GET", route, Map.of(), null, physical, TOKEN).status);
        ControlApi.Response status = get(route, physical);
        assertEquals(200, status.status);
        assertTrue(status.body.contains("ADB_UNAVAILABLE"));
        assertFalse(status.body.contains(TOKEN));
        for (String p : List.of(route + "/", route + "?", "/v1/vpn/status", "/v1/tunnel", "/v1/keys", "/v1/status"))
            assertEquals(403, get(p, physical).status);
        for (String method : List.of("POST", "PUT", "DELETE", "get"))
            assertEquals(403, send(method, route, "{}", physical).status);
        assertEquals("", physical.calls);
        physical.physical = false;
        assertEquals(403, get(route, physical).status);
        assertEquals(403, get(route, new Fake()).status);
    }

    private static final class Fake implements ControlApi.Backend {
        boolean physical;
        public boolean recoveryOnly() { return physical; }
        boolean restricted;
        public boolean statusOnly() { return restricted; }
        public Map<String,Object> vpnStatus() { return VpnPolicy.status("test", restricted); }
        String calls = "";
        ControlApi.ApiException failure;
        RuntimeException crash;
        String lastKind, lastMode, lastIdentity, lastKeys, lastLanguage;
        List<String> lastAllow, lastDeny;
        Boolean lastBoolean;
        private Map<String,Object> result(String name) throws ControlApi.ApiException {
            calls = calls.isEmpty() ? name : calls + "," + name;
            if (failure != null) throw failure;
            if (crash != null) throw crash;
            Map<String,Object> map = new LinkedHashMap<>();
            map.put("endpoint", name);
            return map;
        }
        public Map<String,Object> status() throws ControlApi.ApiException { return result("status"); }
        public Map<String,Object> tunnel() throws ControlApi.ApiException { return result("tunnel"); }
        public Map<String,Object> setTunnel(boolean enabled) throws ControlApi.ApiException { lastBoolean = enabled; return result("setTunnel"); }
        public Map<String,Object> networks() throws ControlApi.ApiException { return result("networks"); }
        public Map<String,Object> network(String kind) throws ControlApi.ApiException { lastKind = kind; return result("network"); }
        public Map<String,Object> setNetwork(String kind, String mode, List<String> allow, List<String> deny) throws ControlApi.ApiException {
            lastKind = kind; lastMode = mode; lastAllow = allow; lastDeny = deny; return result("setNetwork");
        }
        public Map<String,Object> networkAction(String kind, String identity, boolean allow) throws ControlApi.ApiException {
            lastKind = kind; lastIdentity = identity; lastBoolean = allow; return result("networkAction");
        }
        public Map<String,Object> keys() throws ControlApi.ApiException { return result("keys"); }
        public Map<String,Object> setKeys(String text) throws ControlApi.ApiException { lastKeys = text; return result("setKeys"); }
        public Map<String,Object> usb() throws ControlApi.ApiException { return result("usb"); }
        public Map<String,Object> setUsb(boolean enabled) throws ControlApi.ApiException { lastBoolean = enabled; return result("setUsb"); }
        public Map<String,Object> bluetooth() throws ControlApi.ApiException { return result("bluetooth"); }
        public Map<String,Object> setBluetooth(boolean enabled) throws ControlApi.ApiException { lastBoolean = enabled; return result("setBluetooth"); }
        public Map<String,Object> bluetoothPairing() throws ControlApi.ApiException { return result("pairing"); }
        public Map<String,Object> adbMode() throws ControlApi.ApiException { return result("adbMode"); }
        public Map<String,Object> setAdbMode(boolean root) throws ControlApi.ApiException { lastBoolean = root; return result("setAdbMode"); }
        public Map<String,Object> diagnostics() throws ControlApi.ApiException { return result("diagnostics"); }
        public Map<String,Object> connection() throws ControlApi.ApiException { return result("connection"); }
        public Map<String,Object> language() throws ControlApi.ApiException { return result("language"); }
        public Map<String,Object> setLanguage(String tag) throws ControlApi.ApiException { lastLanguage = tag; return result("setLanguage"); }
    }

    private static Map<String,String> headers(String value) {
        Map<String,String> map = new HashMap<>();
        map.put("Authorization", value);
        return map;
    }
    private static ControlApi.Response get(String path, Fake backend) {
        return ControlApi.handle("GET", path, headers("Bearer " + TOKEN), null, backend, TOKEN);
    }
    private static ControlApi.Response send(String method, String path, String json, Fake backend) {
        return ControlApi.handle(method, path, headers("Bearer " + TOKEN),
            json == null ? null : json.getBytes(StandardCharsets.UTF_8), backend, TOKEN);
    }
    private static Map<?,?> parsed(ControlApi.Response response) {
        return (Map<?,?>) Json.parse(response.body);
    }
    private static void assertError(ControlApi.Response response, int status, String code) {
        assertEquals(response.body, status, response.status);
        Map<?,?> body = parsed(response);
        assertEquals(Boolean.FALSE, body.get("ok"));
        assertEquals(code, body.get("error"));
    }

    @Test public void everyRouteRequiresTheExactBearerToken() {
        Fake backend = new Fake();
        assertError(ControlApi.handle("GET", "/v1/status", null, null, backend, TOKEN), 401, "unauthorized");
        assertError(ControlApi.handle("GET", "/v1/status", headers(""), null, backend, TOKEN), 401, "unauthorized");
        assertError(ControlApi.handle("GET", "/v1/status", headers("Bearer wrong"), null, backend, TOKEN), 401, "unauthorized");
        assertError(ControlApi.handle("GET", "/v1/status", headers(TOKEN), null, backend, TOKEN), 401, "unauthorized");
        assertEquals(200, get("/v1/status", backend).status);
        assertEquals("status", backend.calls);
    }
    @Test public void authorizationHeaderNameIsCaseInsensitive() {
        Fake backend = new Fake();
        Map<String,String> headers = new HashMap<>();
        headers.put("authorization", "Bearer " + TOKEN);
        assertEquals(200, ControlApi.handle("GET", "/v1/status", headers, null, backend, TOKEN).status);
    }
    @Test public void successEnvelopeCarriesBackendData() {
        Fake backend = new Fake();
        ControlApi.Response response = get("/v1/status", backend);
        Map<?,?> body = parsed(response);
        assertEquals(Boolean.TRUE, body.get("ok"));
        assertEquals("status", ((Map<?,?>) body.get("data")).get("endpoint"));
    }
    @Test public void unknownPathAndWrongMethodAreReported() {
        Fake backend = new Fake();
        assertError(get("/v1/missing", backend), 404, "not_found");
        assertError(ControlApi.handle("POST", "/v1/status", headers("Bearer " + TOKEN), null, backend, TOKEN), 405, "method_not_allowed");
        assertError(ControlApi.handle("POST", "/v1/tunnel", headers("Bearer " + TOKEN),
            "{}".getBytes(StandardCharsets.UTF_8), backend, TOKEN), 405, "method_not_allowed");
    }
    @Test public void queryStringIsIgnored() {
        Fake backend = new Fake();
        assertEquals(200, get("/v1/status?probe=1", backend).status);
        assertEquals("status", backend.calls);
    }
    @Test public void oversizedAndMalformedBodiesAreRejected() {
        Fake backend = new Fake();
        byte[] huge = new byte[ControlApi.MAX_BODY + 1];
        Arrays.fill(huge, (byte) 'a');
        assertError(ControlApi.handle("PUT", "/v1/tunnel", headers("Bearer " + TOKEN), huge, backend, TOKEN), 413, "payload_too_large");
        assertError(send("PUT", "/v1/tunnel", "{oops", backend), 400, "bad_request");
        assertError(ControlApi.handle("PUT", "/v1/tunnel", headers("Bearer " + TOKEN),
            new byte[]{(byte) 0xC3}, backend, TOKEN), 400, "bad_request");
        assertEquals("", backend.calls);
    }
    @Test public void tunnelGetAndPut() {
        Fake backend = new Fake();
        assertEquals(200, get("/v1/tunnel", backend).status);
        assertEquals(200, send("PUT", "/v1/tunnel", "{\"enabled\":true}", backend).status);
        assertEquals(Boolean.TRUE, backend.lastBoolean);
        assertEquals(200, send("PUT", "/v1/tunnel", "{\"enabled\":false}", backend).status);
        assertEquals(Boolean.FALSE, backend.lastBoolean);
        assertError(send("PUT", "/v1/tunnel", "{}", backend), 400, "bad_request");
        assertError(send("PUT", "/v1/tunnel", "{\"enabled\":\"yes\"}", backend), 400, "bad_request");
    }
    @Test public void networksListAndRules() {
        Fake backend = new Fake();
        assertEquals(200, get("/v1/networks", backend).status);
        assertEquals(200, get("/v1/networks/wifi", backend).status);
        assertEquals(200, get("/v1/networks/mobile", backend).status);
        assertEquals(200, get("/v1/networks/bluetooth", backend).status);
        assertError(get("/v1/networks/ethernet", backend), 400, "bad_request");
        assertEquals(200, send("PUT", "/v1/networks/bluetooth",
            "{\"mode\":\"allowlist\",\"allow\":[\"bnep0\"],\"deny\":[]}", backend).status);
        assertEquals("bluetooth", backend.lastKind);
        assertEquals("allowlist", backend.lastMode);
        assertEquals(List.of("bnep0"), backend.lastAllow);
        assertEquals(List.of(), backend.lastDeny);
        assertEquals(200, send("PUT", "/v1/networks/wifi", "{\"mode\":\"denylist\"}", backend).status);
        assertEquals(List.of(), backend.lastAllow);
        assertError(send("PUT", "/v1/networks/wifi", "{\"mode\":\"custom\"}", backend), 400, "bad_request");
        assertError(send("PUT", "/v1/networks/wifi", "{\"mode\":\"allowlist\",\"allow\":[1]}", backend), 400, "bad_request");
        assertError(send("PUT", "/v1/networks/wifi", "{}", backend), 400, "bad_request");
    }
    @Test public void networkAllowAndRevoke() {
        Fake backend = new Fake();
        assertEquals(200, send("POST", "/v1/networks/wifi/allow", "{\"identity\":\"Anya\"}", backend).status);
        assertEquals("Anya", backend.lastIdentity);
        assertEquals("wifi", backend.lastKind);
        assertEquals(Boolean.TRUE, backend.lastBoolean);
        assertEquals(200, send("POST", "/v1/networks/bluetooth/revoke", "{\"identity\":\"bnep0\"}", backend).status);
        assertEquals(Boolean.FALSE, backend.lastBoolean);
        assertError(send("POST", "/v1/networks/wifi/allow", "{}", backend), 400, "bad_request");
        assertError(send("POST", "/v1/networks/wifi/allow", "{\"identity\":\"\"}", backend), 400, "bad_request");
        assertError(send("POST", "/v1/networks/ethernet/allow", "{\"identity\":\"x\"}", backend), 400, "bad_request");
    }
    @Test public void keysAndUsb() {
        Fake backend = new Fake();
        assertEquals(200, get("/v1/keys", backend).status);
        assertEquals(200, send("PUT", "/v1/keys", "{\"text\":\"ssh-ed25519 AAAA x\"}", backend).status);
        assertEquals("ssh-ed25519 AAAA x", backend.lastKeys);
        assertError(send("PUT", "/v1/keys", "{}", backend), 400, "bad_request");
        assertEquals(200, get("/v1/usb", backend).status);
        assertEquals(200, send("PUT", "/v1/usb", "{\"enabled\":true}", backend).status);
        assertEquals(Boolean.TRUE, backend.lastBoolean);
        assertError(send("PUT", "/v1/usb", "{\"enabled\":1}", backend), 400, "bad_request");
    }
    @Test public void bluetoothAndAdbMode() {
        Fake backend = new Fake();
        assertEquals(200, get("/v1/bluetooth", backend).status);
        assertEquals(200, send("PUT", "/v1/bluetooth", "{\"enabled\":false}", backend).status);
        assertEquals(Boolean.FALSE, backend.lastBoolean);
        assertEquals(200, send("POST", "/v1/bluetooth/pairing", null, backend).status);
        assertEquals(200, get("/v1/adb-mode", backend).status);
        assertEquals(200, send("PUT", "/v1/adb-mode", "{\"root\":true}", backend).status);
        assertEquals(Boolean.TRUE, backend.lastBoolean);
    }
    @Test public void diagnosticsConnectionAndLanguage() {
        Fake backend = new Fake();
        assertEquals(200, get("/v1/diagnostics", backend).status);
        assertEquals(200, get("/v1/connection", backend).status);
        assertEquals(200, get("/v1/language", backend).status);
        assertEquals(200, send("PUT", "/v1/language", "{\"tag\":\"ru\"}", backend).status);
        assertEquals("ru", backend.lastLanguage);
        assertEquals(200, send("PUT", "/v1/language", "{\"tag\":\"system\"}", backend).status);
        assertError(send("PUT", "/v1/language", "{\"tag\":\"de\"}", backend), 400, "bad_request");
    }
    @Test public void backendConflictAndCrashBecomeJsonErrors() {
        Fake conflict = new Fake();
        conflict.failure = new ControlApi.ApiException(409, "conflict", "Bluetooth needs the system dialog");
        ControlApi.Response response = send("PUT", "/v1/bluetooth", "{\"enabled\":true}", conflict);
        assertError(response, 409, "conflict");
        assertEquals("Bluetooth needs the system dialog", parsed(response).get("message"));
        Fake crash = new Fake();
        crash.crash = new IllegalStateException("boom");
        assertError(get("/v1/status", crash), 500, "internal");
    }

    @Test public void responseBodyIsValidUtf8Json() {
        Fake backend = new Fake();
        ControlApi.Response response = get("/v1/status", backend);
        String text = new String(response.body.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
        assertEquals(response.body, text);
        assertTrue(response.body.startsWith("{\"ok\":"));
    }
}
