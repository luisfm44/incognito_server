package co.com.middleware.cypher.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public class WsEnvelope {
    private String type; // message | ack | error | ping
    private Map<String, Object> payload;

    public WsEnvelope() {}
    public WsEnvelope(String type, Map<String, Object> payload) { this.type = type; this.payload = payload; }

    public String getType() { return type; }
    public void setType(String type) { this.type = type; }

    public Map<String, Object> getPayload() { return payload; }
    public void setPayload(Map<String, Object> payload) { this.payload = payload; }
}