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
public class MiningColumnDefinition implements Serializable {

    private static final long serialVersionUID = 1L;

    private String name;
    private String dataType;
    private String description;
}
