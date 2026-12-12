package com.courier.modules.vendorbilling.portal;

import com.courier.shared.exception.BusinessRuleException;

/** Partner portal uploads: PDF, JPEG or PNG, read from the file's first bytes (never the declared type), at most 5 MB. */
final class PortalFiles {

    static final int MAX_BYTES = 5 * 1024 * 1024;

    private PortalFiles() {
    }

    /** The file's real type and the extension to store it under. */
    record Kind(String contentType, String extension) {
    }

    static Kind kindOf(byte[] b) {
        if (b == null || b.length == 0) throw new BusinessRuleException("Choose a file to upload.");
        if (b.length > MAX_BYTES) throw new BusinessRuleException("The file is larger than 5 MB. Upload a smaller scan or photo.");
        if (b.length >= 5 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F' && b[4] == '-') {
            return new Kind("application/pdf", "pdf");
        }
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return new Kind("image/jpeg", "jpg");
        }
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return new Kind("image/png", "png");
        }
        throw new BusinessRuleException("Upload a PDF, JPEG or PNG file.");
    }
}
