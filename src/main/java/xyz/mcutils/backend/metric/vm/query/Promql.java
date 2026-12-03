package xyz.mcutils.backend.metric.vm.query;

import lombok.experimental.UtilityClass;

import java.util.Map;

/**
 * Selector formatting shared by queries and the write path, so a label value is escaped the same
 * way wherever it is rendered.
 */
@UtilityClass
public class Promql {

    /**
     * Appends a label value, escaping backslashes, quotes and newlines so the surrounding quoted
     * string stays valid.
     */
    public static void appendEscapedLabelValue(StringBuilder builder, String value) {
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character == '\n') {
                builder.append("\\n");
                continue;
            }
            if (character == '\\' || character == '"') {
                builder.append('\\');
            }
            builder.append(character);
        }
    }

    /**
     * Selector of a metric restricted by exact label matches, e.g. {@code up{service="api"}}.
     */
    public static String selector(String metricName, Map<String, String> exactLabels) {
        if (exactLabels.isEmpty()) {
            return metricName;
        }
        StringBuilder builder = new StringBuilder(metricName).append('{');
        boolean first = true;
        for (Map.Entry<String, String> label : exactLabels.entrySet()) {
            if (!first) {
                builder.append(',');
            }
            first = false;
            builder.append(label.getKey()).append("=\"");
            appendEscapedLabelValue(builder, label.getValue());
            builder.append('"');
        }
        return builder.append('}').toString();
    }
}
