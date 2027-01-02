package io.yak.ops.mining.api.spi;

import java.io.File;
import java.sql.Connection;

/** Runtime services provided by the Worker task plugin to a mining engine. */
public interface MiningExecutionContext {

    Connection openConnection(int datasourceId) throws Exception;

    File getWorkingDirectory();

    boolean isCanceled();

    void checkCanceled() throws Exception;

    void log(String message);

    void reportProgress(String stage, int percent);

    void registerProcessId(int processId);
}
