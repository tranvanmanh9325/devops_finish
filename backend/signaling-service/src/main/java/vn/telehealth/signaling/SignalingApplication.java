package vn.telehealth.signaling;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

@SpringBootApplication
@EnableWebSocket
@EnableScheduling
public class SignalingApplication {

    public static void main(String[] args) {
        SpringApplication.run(SignalingApplication.class, args);
    }

    @Bean
    WebSocketConfigurer webSocket(SignalingHandler handler,
            @org.springframework.beans.factory.annotation.Value("${app.allowed-origin}") String origin) {
        return registry -> registry.addHandler(handler, "/ws/signaling").setAllowedOrigins(origin);
    }

    @Bean
    ServletServerContainerFactoryBean webSocketLimits() {
        var container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(64 * 1024); // SDP offers are a few kilobytes
        return container;
    }

    @Bean
    ThreadPoolTaskScheduler taskScheduler() {
        return new ThreadPoolTaskScheduler();
    }
}
