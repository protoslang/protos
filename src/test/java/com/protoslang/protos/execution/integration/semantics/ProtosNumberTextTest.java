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
package com.protoslang.protos.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import com.protoslang.protos.runtime.ProtosFloatValue;
import com.protoslang.protos.runtime.ProtosObjectValue;
import com.protoslang.protos.runtime.ProtosStringValue;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/** An independent exact rounding-interval oracle, rather than a host Float formatter. */
final class ProtosNumberTextTest {
    @Test
    void canonicalDigitsMatchExactBinary64RoundingIntervals() throws Exception {
        try (ProtosHostedExecutionTestFixture hosted = open()) {
            ProtosObjectValue text = assertInstanceOf(ProtosObjectValue.class,
                    hosted.evaluatePersistent("<number-text>", "import(\"std:text\")"));
            for (double value : new double[] {
                    Double.MIN_VALUE, Double.MIN_NORMAL, Double.MAX_VALUE,
                    0.001, 1e7, 1.0, 0.1, 0.1 + 0.2, 1e23,
                    562949953421312.25, 562949953421312.75}) {
                neighbors(hosted, text, value);
            }
            // Binary and decimal binade boundaries exercise both endpoint parities,
            // normal/subnormal transitions, carry and both layout cutovers.
            for (int exponent = -1074; exponent <= 1023; exponent += 32) {
                neighbors(hosted, text, Math.scalb(1.0, exponent));
            }
            for (int exponent = -323; exponent <= 308; exponent += 16) {
                neighbors(hosted, text, Math.pow(10.0, exponent));
            }
            SplittableRandom random = new SplittableRandom(267);
            for (int index = 0; index < 2048; index++) {
                double value = Double.longBitsToDouble(random.nextLong() & Long.MAX_VALUE);
                if (Double.isFinite(value) && value > 0) {
                    assertCanonical(hosted, text, value);
                }
            }
        }
    }

    private static void neighbors(
            ProtosHostedExecutionTestFixture hosted, ProtosObjectValue text, double value) {
        for (double candidate : new double[] {Math.nextDown(value), value, Math.nextUp(value)}) {
            if (Double.isFinite(candidate) && candidate > 0) {
                assertCanonical(hosted, text, candidate);
            }
        }
    }

    private static void assertCanonical(
            ProtosHostedExecutionTestFixture hosted, ProtosObjectValue text, double magnitude) {
        String positive = layout(shortestInInterval(magnitude));
        for (double value : new double[] {magnitude, -magnitude}) {
            String expected = value < 0 ? "-" + positive : positive;
            // Both internal representations must enter the same ordinary source closure.
            for (Object representation : List.of(value, new ProtosFloatValue(value))) {
                ProtosStringValue actual = assertInstanceOf(ProtosStringValue.class,
                        hosted.callEntered(() -> ProtosInvocation.invokeMessage(
                                text, "numberText", List.of(representation), hosted.activation())));
                assertEquals(expected, actual.value(), () -> Long.toHexString(Double.doubleToRawLongBits(value)));
                assertEquals(Double.doubleToRawLongBits(value),
                        Double.doubleToRawLongBits(Double.parseDouble(actual.value())));
            }
        }
    }

    /**
     * Enumerate admissible coefficient intervals on successive decimal grids. Binary64
     * midpoint endpoints and their inclusivity are computed exactly, without converting any
     * candidate back to double. This is independent of the guest's candidate-conversion search.
     */
    private static BigDecimal shortestInInterval(double value) {
        BigDecimal exact = new BigDecimal(value);
        BigDecimal two = BigDecimal.valueOf(2);
        BigDecimal lower = exact.add(new BigDecimal(Math.nextDown(value))).divide(two);
        BigDecimal upper = value == Double.MAX_VALUE
                ? exact.add(new BigDecimal(Math.ulp(value)).divide(two))
                : exact.add(new BigDecimal(Math.nextUp(value))).divide(two);
        boolean inclusive = (Double.doubleToRawLongBits(value) & 1) == 0;
        int order = exact.precision() - exact.scale() - 1;
        for (int digits = 1; digits <= 17; digits++) {
            BigDecimal best = null;
            BigDecimal distance = null;
            BigInteger smallest = BigInteger.TEN.pow(digits - 1);
            BigInteger largest = smallest.multiply(BigInteger.TEN).subtract(BigInteger.ONE);
            // A rounding interval can straddle a decimal order boundary.
            for (int exponent = order - digits; exponent <= order - digits + 2; exponent++) {
                BigDecimal step = BigDecimal.ONE.scaleByPowerOfTen(exponent);
                BigInteger first = lower.divide(step, 0, RoundingMode.CEILING).toBigIntegerExact();
                BigInteger last = upper.divide(step, 0, RoundingMode.FLOOR).toBigIntegerExact();
                if (!inclusive && new BigDecimal(first).multiply(step).compareTo(lower) == 0) {
                    first = first.add(BigInteger.ONE);
                }
                if (!inclusive && new BigDecimal(last).multiply(step).compareTo(upper) == 0) {
                    last = last.subtract(BigInteger.ONE);
                }
                first = first.max(smallest);
                last = last.min(largest);
                if (first.compareTo(last) > 0) continue;
                BigInteger coefficient = exact.divide(step, 0, RoundingMode.HALF_EVEN)
                        .toBigIntegerExact().max(first).min(last);
                BigDecimal candidate = new BigDecimal(coefficient).multiply(step);
                BigDecimal delta = exact.subtract(candidate).abs();
                if (best == null || delta.compareTo(distance) < 0
                        || (delta.compareTo(distance) == 0 && evenOnCommonGrid(candidate, best))) {
                    best = candidate;
                    distance = delta;
                }
            }
            if (best != null) return best.stripTrailingZeros();
        }
        throw new AssertionError("binary64 must have an admissible decimal with at most 17 digits");
    }

    private static boolean evenOnCommonGrid(BigDecimal candidate, BigDecimal other) {
        int scale = Math.max(candidate.scale(), other.scale());
        return !candidate.setScale(scale).unscaledValue().testBit(0);
    }

    private static String layout(BigDecimal decimal) {
        String digits = decimal.unscaledValue().toString();
        int position = digits.length() - decimal.scale();
        int order = position - 1;
        if (order < -3 || order >= 7) {
            return digits.charAt(0) + "." + (digits.length() == 1 ? "0" : digits.substring(1)) + "E" + order;
        }
        if (position <= 0) return "0." + "0".repeat(-position) + digits;
        if (position < digits.length()) return digits.substring(0, position) + "." + digits.substring(position);
        return digits + "0".repeat(position - digits.length()) + ".0";
    }

    private static ProtosHostedExecutionTestFixture open() throws Exception {
        return ProtosHostedExecutionTestFixture.open(new ProtosCoreBootstrap().bootstrap(
                Path.of("protos", "lib", "core"),
                new ProtosStandardLibraryModuleResolver(Path.of("protos", "lib"))));
    }
}
