/* Responsibility: names of uploaded files cannot contain a path or control characters. */
package com.smartfactory.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class UploadedNameTest {

    @Test
    void fileNamesCannotContainAPath() {
        assertThat(UploadedName.clean("../../etc/x.csv")).isEqualTo("x.csv");
        assertThat(UploadedName.clean("C:\\temp\\x.csv")).isEqualTo("x.csv");
        assertThat(UploadedName.clean("a\0b\n.csv")).isEqualTo("a_b_.csv");
        assertThat(UploadedName.clean("x".repeat(400) + ".csv")).hasSize(255).endsWith(".csv");
        assertThat(UploadedName.clean(null)).isEmpty();
    }
}
