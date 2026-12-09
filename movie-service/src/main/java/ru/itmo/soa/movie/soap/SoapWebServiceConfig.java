package ru.itmo.soa.movie.soap;

import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import ru.itmo.soa.movie.controller.MoviesApiController;
import ru.itmo.soa.movie.controller.mapper.MovieApiMapper;
import ru.itmo.soa.movie.service.MovieService;
import org.springframework.ws.config.annotation.EnableWs;
import org.springframework.ws.transport.http.MessageDispatcherServlet;
import org.springframework.ws.wsdl.wsdl11.SimpleWsdl11Definition;

@Configuration
@EnableWs
public class SoapWebServiceConfig {

    @Bean
    @Profile("soap-only")
    public MoviesApiController movieUseCases(MovieService service, MovieApiMapper mapper) {
        return new MoviesApiController(service, mapper);
    }

    @Bean
    public ServletRegistrationBean<MessageDispatcherServlet> messageDispatcherServlet(
            ApplicationContext applicationContext) {
        MessageDispatcherServlet servlet = new MessageDispatcherServlet();
        servlet.setApplicationContext(applicationContext);
        servlet.setTransformWsdlLocations(true);
        return new ServletRegistrationBean<>(servlet, "/ws/*");
    }

    @Bean(name = "movie")
    public SimpleWsdl11Definition movieWsdl() {
        return new SimpleWsdl11Definition(new ClassPathResource("wsdl/movie.wsdl"));
    }
}
