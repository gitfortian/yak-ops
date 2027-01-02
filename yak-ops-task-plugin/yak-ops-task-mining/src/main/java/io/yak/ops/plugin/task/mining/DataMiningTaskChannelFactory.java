package io.yak.ops.plugin.task.mining;

import io.yak.ops.plugin.task.api.TaskChannel;
import io.yak.ops.plugin.task.api.TaskChannelFactory;
import io.yak.ops.plugin.task.api.TaskConstants;

import com.google.auto.service.AutoService;

@AutoService(TaskChannelFactory.class)
public class DataMiningTaskChannelFactory implements TaskChannelFactory {

    @Override
    public String getName() {
        return TaskConstants.TASK_TYPE_DATA_MINING;
    }

    @Override
    public TaskChannel create() {
        return new DataMiningTaskChannel();
    }
}
