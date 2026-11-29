package ru.itmo.soa.oscar.config;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.consul.serviceregistry.ConsulAutoRegistration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class InstanceHeaderFilter extends OncePerRequestFilter {

    private static final Logger REQUEST_LOG = LoggerFactory.getLogger("http.requests");

    private final ObjectProvider<ConsulAutoRegistration> registration;
    private final String configuredId;

    public InstanceHeaderFilter(ObjectProvider<ConsulAutoRegistration> registration,
            @Value("${spring.cloud.consul.discovery.instance-id}") String configuredId) {
        this.registration = registration;
        this.configuredId = configuredId;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        long started = System.nanoTime();
        String instanceId = configuredId;
        boolean failed = false;
        try {
            ConsulAutoRegistration activeRegistration = registration.getIfAvailable();
            instanceId = activeRegistration == null
                    ? ConsulAutoRegistration.normalizeForDns(configuredId)
                    : activeRegistration.getInstanceId();
            response.setHeader("X-Oscar-Instance", instanceId);
            response.setHeader("X-Instance", instanceId);
            // Проверка старого ID не должна признать новую реплику на переиспользованном IP здоровой.
            String expectedId = request.getHeader("X-Consul-Check-Instance");
            if (expectedId != null
                    && request.getRequestURI().equals(request.getContextPath() + "/actuator/health")
                    && !instanceId.equals(ConsulAutoRegistration.normalizeForDns(expectedId))) {
                response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
                return;
            }
            chain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException | Error failure) {
            failed = true;
            throw failure;
        } finally {
            int status = response.getStatus();
            if (failed && !response.isCommitted()) {
                // Необработанное исключение превратится в 500 при error-dispatch контейнера.
                status = HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
            }
            REQUEST_LOG.info("HTTP method={} path={} status={} duration_ms={} instance={}",
                    request.getMethod(), request.getRequestURI(), status,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), instanceId);
        }
    }
}
