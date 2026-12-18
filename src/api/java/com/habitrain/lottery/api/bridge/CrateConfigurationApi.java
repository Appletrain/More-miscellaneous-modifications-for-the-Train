package com.habitrain.lottery.api.bridge;

import java.util.Objects;

/** Server-local content integration using the same validation and persistence as the admin editor. */
public final class CrateConfigurationApi {
    private CrateConfigurationApi() {}
    public interface Service {
        String configJson();
        boolean applyConfigJson(String json);
        String configError();
    }
    private static volatile Service service;
    public static synchronized void install(Service impl) {
        if (service != null) throw new IllegalStateException("Crate configuration already installed");
        service = Objects.requireNonNull(impl);
    }
    public static Service service() { return Objects.requireNonNull(service, "Crate service not initialized"); }
}
