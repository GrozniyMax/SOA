package ru.itmo.soa.movie.config;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.cloud.consul.serviceregistry.ConsulAutoRegistration;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class InstanceHeaderFilterTest {

    private InstanceHeaderFilter filter() {
        ConsulAutoRegistration registration = mock(ConsulAutoRegistration.class);
        when(registration.getInstanceId()).thenReturn("actual-consul-id");
        StaticListableBeanFactory beans = new StaticListableBeanFactory(Map.of("registration", registration));
        return new InstanceHeaderFilter(beans.getBeanProvider(ConsulAutoRegistration.class), "configured-id");
    }

    @Test
    void logsRequestWithActualRegistrationId(CapturedOutput output) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter().doFilter(new MockHttpServletRequest("POST", "/movies/search"), response,
                (request, result) -> response.setStatus(200));

        assertThat(response.getHeader("X-Movie-Instance")).isEqualTo("actual-consul-id");
        assertThat(output.getOut()).contains("HTTP method=POST path=/movies/search status=200")
                .containsPattern("duration_ms=\\d+ instance=actual-consul-id");
    }

    @Test
    void logsHealthCheckRejectedBeforeController(CapturedOutput output) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/health");
        request.addHeader("X-Consul-Check-Instance", "old-instance");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean called = new AtomicBoolean();
        filter().doFilter(request, response, (req, result) -> called.set(true));

        assertThat(called).isFalse();
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(output.getOut()).contains("HTTP method=GET path=/actuator/health status=503");
    }

    @Test
    void logsUnhandledFailureAs500AndPreservesException(CapturedOutput output) {
        ServletException failure = new ServletException("unhandled failure");
        assertThatThrownBy(() -> filter().doFilter(new MockHttpServletRequest("GET", "/failure"),
                new MockHttpServletResponse(), (request, response) -> { throw failure; }))
                .isSameAs(failure);
        assertThat(output.getOut()).contains("HTTP method=GET path=/failure status=500");
    }
}
