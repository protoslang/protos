/*
 * THE LICENSED WORK IS PROVIDED UNDER THE TERMS OF THE ADAPTIVE PUBLIC LICENSE
 * ("LICENSE") AS FIRST COMPLETED BY: Guillermo Adrián Molina. ANY USE, PUBLIC
 * DISPLAY, PUBLIC PERFORMANCE, REPRODUCTION OR DISTRIBUTION OF, OR PREPARATION OF
 * DERIVATIVE WORKS BASED ON, THE LICENSED WORK CONSTITUTES RECIPIENT'S ACCEPTANCE
 * OF THIS LICENSE AND ITS TERMS, WHETHER OR NOT SUCH RECIPIENT READS THE TERMS OF
 * THE LICENSE. "LICENSED WORK" AND "RECIPIENT" ARE DEFINED IN THE LICENSE. A COPY
 * OF THE LICENSE IS LOCATED IN THE TEXT FILE ENTITLED "LICENSE.TXT" ACCOMPANYING
 * THE CONTENTS OF THIS FILE. IF A COPY OF THE LICENSE DOES NOT ACCOMPANY THIS
 * FILE, A COPY OF THE LICENSE MAY ALSO BE OBTAINED AT THE FOLLOWING WEB SITE:
 * https://github.com/protoslang/protos
 *
 * Software distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License for
 * the specific language governing rights and limitations under the License.
 */
package com.protoslang.protos.cli;

import com.protoslang.protos.runtime.ProtosArrayValue;
import com.protoslang.protos.runtime.ProtosComplexNumericSupport;
import com.protoslang.protos.runtime.ProtosIdentityMapValue;
import com.protoslang.protos.runtime.ProtosMapValue;
import com.protoslang.protos.runtime.ProtosNullValue;
import com.protoslang.protos.runtime.ProtosNumericValueSupport;
import com.protoslang.protos.runtime.ProtosObjectValue;
import com.protoslang.protos.runtime.ProtosStringValue;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;

final class ProtosValueRenderer {
    String render(Object value) {
        StringBuilder text = new StringBuilder();
        for (Object part : parts(value)) {
            text.append(part instanceof ProtosStringValue string ? string.value() : diagnosticNumber(part));
        }
        return text.toString();
    }

    /** Literal text and genuine numeric leaves, without calling guest code. */
    List<Object> parts(Object value) {
        List<Object> result = new ArrayList<>();
        collect(value, new IdentityHashMap<>(), 0, result);
        return result;
    }

    private void collect(
            Object value, IdentityHashMap<Object, Boolean> seen, int depth, List<Object> result) {
        if (value == ProtosNullValue.INSTANCE) {
            text(result, "null");
        } else if (value == Boolean.TRUE) {
            text(result, "true");
        } else if (value == Boolean.FALSE) {
            text(result, "false");
        } else if (ProtosNumericValueSupport.isCurrentInteger(value)
                || ProtosNumericValueSupport.isCurrentFloat(value)
                || ProtosNumericValueSupport.isFraction(value)
                || ProtosComplexNumericSupport.isComplex(value)) {
            result.add(value);
        } else if (value instanceof ProtosStringValue string) {
            text(result, "\"" + string.value().replace("\\", "\\\\").replace("\"", "\\\"") + "\"");
        } else if (depth > 7) {
            text(result, "...");
        } else if (seen.put(value, true) != null) {
            text(result, "<cycle>");
        } else {
            try {
                if (value instanceof ProtosArrayValue array) {
                    text(result, "[");
                    boolean first = true;
                    for (Object element : array.indexedSnapshot()) {
                        if (!first) text(result, ", ");
                        first = false;
                        collect(element, seen, depth + 1, result);
                    }
                    text(result, "]");
                } else if (value instanceof ProtosMapValue map) {
                    text(result, "{");
                    boolean first = true;
                    for (var entry : map.keyedSnapshot()) {
                        if (!first) text(result, ", ");
                        first = false;
                        collect(entry.key(), seen, depth + 1, result);
                        text(result, ": ");
                        collect(entry.value(), seen, depth + 1, result);
                    }
                    text(result, "}");
                } else if (value instanceof ProtosIdentityMapValue map) {
                    text(result, "IdentityMap{");
                    boolean first = true;
                    for (var entry : map.keyedSnapshot()) {
                        if (!first) text(result, ", ");
                        first = false;
                        collect(entry.key(), seen, depth + 1, result);
                        text(result, ": ");
                        collect(entry.value(), seen, depth + 1, result);
                    }
                    text(result, "}");
                } else {
                    text(result, value instanceof ProtosObjectValue ? "<object>" : "<value>");
                }
            } finally {
                seen.remove(value);
            }
        }
    }

    private static void text(List<Object> result, String text) {
        result.add(new ProtosStringValue(text));
    }

    private static String diagnosticNumber(Object value) {
        if (ProtosNumericValueSupport.isCurrentInteger(value)) {
            return ProtosNumericValueSupport.integerDecimalText(value);
        }
        if (ProtosNumericValueSupport.isCurrentFloat(value)) {
            return Double.toString(ProtosNumericValueSupport.currentFloatValue(value));
        }
        if (ProtosNumericValueSupport.isFraction(value)) {
            return ProtosNumericValueSupport.integerDecimalText(
                            ProtosNumericValueSupport.fractionNumerator(value))
                    + "/" + ProtosNumericValueSupport.integerDecimalText(
                            ProtosNumericValueSupport.fractionDenominator(value));
        }
        return "Complex(" + diagnosticNumber(ProtosComplexNumericSupport.real(value))
                + ", " + diagnosticNumber(ProtosComplexNumericSupport.imaginary(value)) + ")";
    }
}
