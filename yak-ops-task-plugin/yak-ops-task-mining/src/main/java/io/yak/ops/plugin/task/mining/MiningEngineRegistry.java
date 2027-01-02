package io.yak.ops.plugin.task.mining;

import io.yak.ops.mining.api.error.MiningErrorCode;
import io.yak.ops.mining.api.error.MiningException;
import io.yak.ops.mining.api.spi.MiningEngine;

import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceLoader;

/** Lazy ServiceLoader registry for MiningEngine plugins; never initializes engines at class load. */
public class MiningEngineRegistry {

    private volatile Map<String, MiningEngine> engines;

    public MiningEngine require(String engineType, String algorithmCode) {
        String type = StringUtils.defaultIfBlank(engineType, "PYTHON").trim().toUpperCase(Locale.ROOT);
        MiningEngine engine = load().get(type);
        if (engine == null) {
            throw new MiningException(MiningErrorCode.INVALID_PLAN, "未找到执行引擎：" + type);
        }
        if (!engine.supports(algorithmCode)) {
            throw new MiningException(MiningErrorCode.INVALID_PLAN,
                    "执行引擎 " + type + " 不支持算法：" + algorithmCode);
        }
        return engine;
    }

    public List<MiningEngine> list() {
        return new ArrayList<>(load().values());
    }

    private Map<String, MiningEngine> load() {
        Map<String, MiningEngine> current = engines;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (engines != null) {
                return engines;
            }
            Map<String, MiningEngine> loaded = new LinkedHashMap<>();
            try {
                for (MiningEngine engine : ServiceLoader.load(MiningEngine.class)) {
                    loaded.put(engine.type().trim().toUpperCase(Locale.ROOT), engine);
                }
            } catch (Exception ignored) {
                // fall through to python engine fallback below
            }
            if (!loaded.containsKey("PYTHON")) {
                MiningEngine fallback = loadPythonFallback();
                if (fallback != null) {
                    loaded.put("PYTHON", fallback);
                }
            }
            engines = Collections.unmodifiableMap(loaded);
            return engines;
        }
    }

    private MiningEngine loadPythonFallback() {
        try {
            Class<?> type = Class.forName("io.yak.ops.mining.engine.python.PythonMiningEngine");
            return (MiningEngine) type.newInstance();
        } catch (Exception exception) {
            return null;
        }
    }
}
