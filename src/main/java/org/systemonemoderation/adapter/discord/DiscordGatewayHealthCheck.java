package org.systemonemoderation.adapter.discord;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Readiness;
import org.systemonemoderation.application.InstanceConfig;

// NFR-010: Readiness probe reporting Discord Gateway status within 500 ms.
@Readiness
@ApplicationScoped
public class DiscordGatewayHealthCheck implements HealthCheck {

    private final InstanceConfig config;
    private final JdaLifecycleManager jdaLifecycleManager;

    @Inject
    public DiscordGatewayHealthCheck(InstanceConfig config, JdaLifecycleManager jdaLifecycleManager) {
        this.config = config;
        this.jdaLifecycleManager = jdaLifecycleManager;
    }

    @Override
    public HealthCheckResponse call() {
        if (!config.discord().enabled()) {
            return HealthCheckResponse.named("discord-gateway")
                    .up()
                    .withData("mode", "disabled")
                    .build();
        }
        boolean connected = jdaLifecycleManager.isConnected();
        return HealthCheckResponse.named("discord-gateway")
                .status(connected)
                .withData("connected", connected)
                .build();
    }
}
