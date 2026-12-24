package com.cinetix.payment.infrastructure.psp;

import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/** Posts the webhook over HTTP so the mock PSP goes through the same filter chain and signature check as a real one. */
public class HttpWebhookSender implements WebhookSender {

    private final RestClient client;
    private final String webhookUrl;

    public HttpWebhookSender(RestClient client, String webhookUrl) {
        this.client = client;
        this.webhookUrl = webhookUrl;
    }

    @Override
    public int send(byte[] body, String signatureHeader) {
        return client.post()
            .uri(webhookUrl)
            .contentType(MediaType.APPLICATION_JSON)
            .header(WebhookSignature.HEADER, signatureHeader)
            .body(body)
            .exchange((request, response) -> response.getStatusCode().value());
    }
}
