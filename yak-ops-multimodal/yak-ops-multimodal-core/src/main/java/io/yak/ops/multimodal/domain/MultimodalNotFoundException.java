package io.yak.ops.multimodal.domain;

public class MultimodalNotFoundException extends IllegalArgumentException {

    public MultimodalNotFoundException(String message) {
        super(message);
    }
}
