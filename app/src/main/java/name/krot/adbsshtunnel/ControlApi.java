package name.krot.adbsshtunnel;

import java.util.*;

/** Loopback JSON control API. Pure Java: Android state is supplied by a Backend. */
public final class ControlApi {

    public interface Backend {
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

    private ControlApi() { }

    /** One request; headers are matched case-insensitively by the caller. */
    public static Response handle(String method, String target, Map<String,String> headers,
                                  byte[] body, Backend backend, String token) {
        throw new UnsupportedOperationException("not implemented");
    }
}
