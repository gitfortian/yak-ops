package io.yak.ops.multimodal.config;

import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@ComponentScan(basePackages = "io.yak.ops.multimodal")
public class MultimodalConfiguration {
}
