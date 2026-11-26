package com.marianciuc.nexifly.integration.connection;

import com.marianciuc.nexifly.integration.connection.ConnectionDtos.FieldMappingRow;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Reads the active (latest) mapping profile of a connection. */
@Component
public class MappingStore {

    public static final String OFFERS = "OFFERS";
    private static final TypeReference<List<FieldMappingRow>> ROWS = new TypeReference<>() {
    };

    private final MappingProfileRepository profiles;
    private final JsonMapper json;

    public MappingStore(MappingProfileRepository profiles, JsonMapper json) {
        this.profiles = profiles;
        this.json = json;
    }

    public Optional<MappingProfileEn> latest(UUID connectionId, String entity) {
        return profiles.findFirstByConnectionIdAndEntityOrderByVersionDesc(connectionId, entity);
    }

    public List<FieldMappingRow> columns(MappingProfileEn profile) {
        return json.readValue(profile.getColumnsJson(), ROWS);
    }

    public String toJson(List<FieldMappingRow> rows) {
        return json.writeValueAsString(rows);
    }
}
