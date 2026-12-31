/*
 * Responsibility: the name of an uploaded file, for display only: nothing is ever stored under it. Drops folders and
 * control characters.
 */
package com.smartfactory.common;

import org.springframework.web.multipart.MultipartFile;

public final class UploadedName {

    private static final int MAX_LENGTH = 255;

    private UploadedName() {
    }

    public static String of(MultipartFile file) {
        return clean(file.getOriginalFilename());
    }

    static String clean(String original) {
        if (original == null) {
            return "";
        }
        String name = original.substring(Math.max(original.lastIndexOf('/'), original.lastIndexOf('\\')) + 1)
                .replaceAll("\\p{C}", "_");
        return name.length() <= MAX_LENGTH ? name : name.substring(name.length() - MAX_LENGTH);
    }
}
