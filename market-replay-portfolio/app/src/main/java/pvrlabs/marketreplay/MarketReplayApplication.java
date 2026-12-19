package pvrlabs.marketreplay;

import org.apache.coyote.http11.AbstractHttp11Protocol;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.tomcat.TomcatConnectorCustomizer;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.filter.RequestContextFilter;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.json.JsonMapper;

@SpringBootApplication
@Configuration
public class MarketReplayApplication {
    public static void main(String[] args) {
        SpringApplication.run(MarketReplayApplication.class, args);
    }

    // Tomcat allocates app read/write buffers per connection; 8 KiB each is
    // unnecessary for this small JSON API.
    @Bean
    public TomcatConnectorCustomizer tomcatConnectorCustomizer() {
        return connector -> {
            if (connector.getProtocolHandler() instanceof AbstractHttp11Protocol<?> protocol) {
                protocol.setProperty("socket.appReadBufSize", "2048");
                protocol.setProperty("socket.appWriteBufSize", "2048");
            }
        };
    }

    @Bean
    public HandlerMapping handlerMapping() {
        return new RequestMappingHandlerMapping();
    }

    @Bean(name = DispatcherServletAutoConfiguration.DEFAULT_DISPATCHER_SERVLET_BEAN_NAME)
    public DispatcherServlet dispatcherServlet(WebApplicationContext context) {
        var dispatcherServlet = new DispatcherServlet(context);
        dispatcherServlet.setDetectAllHandlerMappings(false);
        return dispatcherServlet;
    }

    @Bean
    JacksonJsonHttpMessageConverter cachedJsonHttpMessageConverter(JsonMapper jsonMapper) {
        return new CachedWriterJsonHttpMessageConverter(jsonMapper);
    }

    // The API does not use RequestContextHolder, so prevent Boot from adding its
    // request-context filter to the servlet chain.
    @Bean
    static RequestContextFilter disabledRequestContextFilter() {
        return new RequestContextFilter();
    }

    @Bean
    static FilterRegistrationBean<RequestContextFilter> disabledRequestContextFilterRegistration(
            RequestContextFilter filter) {
        var registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }
}
