package name.krot.adbsshtunnel;

import java.io.IOException;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

final class PackageRestore {
    enum Result { SKIPPED, POLICY_REQUIRED, INVALID_KEYS, REFUSED, REQUESTED }

    private PackageRestore() { }

    static Result request(BooleanSupplier enabled, BooleanSupplier accepted, BooleanSupplier active,
                          Supplier<String> keys, BooleanSupplier start) {
        try {
            if (!enabled.getAsBoolean() || active.getAsBoolean()) return Result.SKIPPED;
            if (!accepted.getAsBoolean()) return Result.POLICY_REQUIRED;
            KeyPolicy.parse(keys.get());
            if (!enabled.getAsBoolean()) return Result.SKIPPED;
            return start.getAsBoolean() ? Result.REQUESTED : Result.REFUSED;
        } catch (IOException invalidKeys) {
            return Result.INVALID_KEYS;
        } catch (RuntimeException denied) {
            // Includes Android 12+ ForegroundServiceStartNotAllowedException.
            return Result.REFUSED;
        }
    }
}
