package io.yak.ops.multimodal.api.vo;

import java.util.ArrayList;
import java.util.List;

import lombok.Data;

@Data
public class SearchResponse {

    private String mode;

    private Integer total;

    private List<SearchHit> hits = new ArrayList<>();
}
