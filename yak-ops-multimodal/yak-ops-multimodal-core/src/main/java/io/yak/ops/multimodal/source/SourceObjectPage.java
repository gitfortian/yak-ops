package io.yak.ops.multimodal.source;

import java.util.ArrayList;
import java.util.List;

import lombok.Data;

@Data
public class SourceObjectPage {

    private List<RemoteObject> objects = new ArrayList<>();

    private String nextToken;
}
