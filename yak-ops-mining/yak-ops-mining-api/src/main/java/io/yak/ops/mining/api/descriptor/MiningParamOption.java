package io.yak.ops.mining.api.descriptor;

import java.io.Serializable;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MiningParamOption implements Serializable {

    private static final long serialVersionUID = 1L;

    private String value;
    private String label;
}
