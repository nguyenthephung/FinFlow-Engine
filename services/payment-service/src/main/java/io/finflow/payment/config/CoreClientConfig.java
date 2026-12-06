package io.finflow.payment.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

@Configuration
public class CoreClientConfig {

    @Bean
    public RestClient coreBankingRestClient(FinflowProperties properties) {
        FinflowProperties.CoreProperties core = properties.core();
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(core.connectTimeoutMs()))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(core.readTimeoutMs()));

        return RestClient.builder()
                .baseUrl(core.baseUrl())
                .requestFactory(requestFactory)
                .build();
    }
}
