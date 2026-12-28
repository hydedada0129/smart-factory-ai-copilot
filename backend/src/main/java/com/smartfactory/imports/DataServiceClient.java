/*
 * Responsibility: calls the internal Python data-service (POST /etl/clean). Error messages meant for the
 * user never contain its address or the technical cause; those go to the log.
 */
package com.smartfactory.imports;

import java.io.IOException;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartfactory.common.error.ApiException;

@Component
public class DataServiceClient {

    private static final Logger log = LoggerFactory.getLogger(DataServiceClient.class);

    private record CleanRequest(ImportType importType, String csv) {
    }

    private final RestClient rest;
    private final ObjectMapper json;

    public DataServiceClient(@Value("${smartfactory.data-service-url}") String baseUrl,
                             @Value("${smartfactory.data-service-connect-timeout}") Duration connectTimeout,
                             @Value("${smartfactory.data-service-read-timeout}") Duration readTimeout,
                             ObjectMapper json) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);
        this.rest = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
        this.json = json;
    }

    /** @throws ApiException 400 if the file is unusable, 503 if the service is */
    public CleanedFile clean(ImportType type, String csv) {
        CleanedFile file;
        try {
            file = rest.post().uri("/etl/clean")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new CleanRequest(type, csv))
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, (request, response) -> {
                        throw refusal(response.getStatusCode().value(), response.getBody().readAllBytes());
                    })
                    .body(CleanedFile.class);
        } catch (RestClientException e) {
            log.error("data-service call failed", e);
            throw unavailable();
        }
        if (file == null || file.accepted() == null || file.rejected() == null
                || file.totalRows() != file.accepted().size() + file.rejected().size()) {
            log.error("data-service returned an inconsistent result");
            throw unavailable();
        }
        return file;
    }

    /** 422 with {error, message} is about the file; anything else is a fault on our side. */
    private ApiException refusal(int status, byte[] body) {
        if (status == 422) {
            try {
                JsonNode node = json.readTree(body);
                if (node.hasNonNull("error") && node.hasNonNull("message")) {
                    return new ApiException(HttpStatus.BAD_REQUEST, node.get("error").asText(),
                            node.get("message").asText());
                }
            } catch (IOException e) {
                log.debug("data-service error body is not JSON", e);
            }
        }
        log.error("data-service answered HTTP {}", status);
        return unavailable();
    }

    private static ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "CLEANING_UNAVAILABLE",
                "The file could not be checked right now; upload it again later");
    }
}
