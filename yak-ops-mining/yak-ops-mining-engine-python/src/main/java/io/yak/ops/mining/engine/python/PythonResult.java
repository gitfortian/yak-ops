package io.yak.ops.mining.engine.python;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Parsed result.json written by runner.py. */
@JsonIgnoreProperties(ignoreUnknown = true)
public class PythonResult {

    private String status;
    private String errorCode;
    private String errorMessage;
    private Map<String, Object> summary = new LinkedHashMap<>();
    private List<Output> outputs = new ArrayList<>();
    private Object samplePreview;
    private Long inputRows;
    private Integer featureCount;

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public void setErrorCode(String errorCode) {
        this.errorCode = errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public Map<String, Object> getSummary() {
        return summary;
    }

    public void setSummary(Map<String, Object> summary) {
        this.summary = summary;
    }

    public List<Output> getOutputs() {
        return outputs;
    }

    public void setOutputs(List<Output> outputs) {
        this.outputs = outputs;
    }

    public Object getSamplePreview() {
        return samplePreview;
    }

    public void setSamplePreview(Object samplePreview) {
        this.samplePreview = samplePreview;
    }

    public Long getInputRows() {
        return inputRows;
    }

    public void setInputRows(Long inputRows) {
        this.inputRows = inputRows;
    }

    public Integer getFeatureCount() {
        return featureCount;
    }

    public void setFeatureCount(Integer featureCount) {
        this.featureCount = featureCount;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Output {

        private String dataset;
        private String fileName;
        private List<Column> columns = new ArrayList<>();
        private Long rowCount;

        public String getDataset() {
            return dataset;
        }

        public void setDataset(String dataset) {
            this.dataset = dataset;
        }

        public String getFileName() {
            return fileName;
        }

        public void setFileName(String fileName) {
            this.fileName = fileName;
        }

        public List<Column> getColumns() {
            return columns;
        }

        public void setColumns(List<Column> columns) {
            this.columns = columns;
        }

        public Long getRowCount() {
            return rowCount;
        }

        public void setRowCount(Long rowCount) {
            this.rowCount = rowCount;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Column {

        private String name;
        private String dataType;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getDataType() {
            return dataType;
        }

        public void setDataType(String dataType) {
            this.dataType = dataType;
        }
    }
}
