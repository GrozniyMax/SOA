package ru.itmo.soa.movie.config;

import java.io.IOException;
import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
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
        ConsulAutoRegistration activeRegistration = registration.getIfAvailable();
        String instanceId = activeRegistration == null
                ? ConsulAutoRegistration.normalizeForDns(configuredId)
                : activeRegistration.getInstanceId();
        response.setHeader("X-Movie-Instance", instanceId);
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
    }
}
