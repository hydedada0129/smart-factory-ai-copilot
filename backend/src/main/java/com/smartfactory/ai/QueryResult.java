/* Responsibility: the table a checked query produced. "truncated" means there were more rows than are shown. */
package com.smartfactory.ai;

import java.util.List;

public record QueryResult(List<String> columns, List<List<Object>> rows, boolean truncated) {
}
