package io.yak.ops.modeling.api.dto.dimension;

import java.util.List;

import lombok.Data;

/** Create a draft model and its fields in one transaction. */
@Data
public class DimensionTableDraftCreateRequest {

    private DimensionTableDTO table;
    private List<DimensionTableFieldDTO> fields;
    private String designId;
}
