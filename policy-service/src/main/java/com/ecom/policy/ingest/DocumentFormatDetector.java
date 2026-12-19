package com.ecom.policy.ingest;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import com.ecom.common.exception.InvalidRequestException;
import com.ecom.policy.document.SourceFormat;

/**
 * Decides whether an upload is a PDF or a Markdown file from its CONTENT and file name. The
 * {@code Content-Type} the client sends is ignored: it is just a claim and costs nothing to fake.
 */
final class DocumentFormatDetector {

    private static final byte[] PDF_SIGNATURE = "%PDF-".getBytes(StandardCharsets.US_ASCII);

    private DocumentFormatDetector() {
    }

    static SourceFormat detect(String filename, byte[] content) {
        String extension = extensionOf(filename);
        if (startsWith(content, PDF_SIGNATURE)) {
            if (!extension.equals("pdf")) {
                throw unsupported("The file content is a PDF but the file name does not end in .pdf.");
            }
            return SourceFormat.PDF;
        }
        if (extension.equals("pdf")) {
            throw unsupported("The file name ends in .pdf but the content is not a PDF document.");
        }
        if (extension.equals("md") || extension.equals("markdown")) {
            requireUtf8Text(content);
            return SourceFormat.MARKDOWN;
        }
        throw unsupported("Only PDF (.pdf) and Markdown (.md, .markdown) documents can be ingested.");
    }

    /** Markdown must be UTF-8 text; binary data (for example a renamed image) is refused. */
    private static void requireUtf8Text(byte[] content) {
        try {
            String text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(content))
                    .toString();
            if (text.indexOf('\0') >= 0) {
                throw unsupported("The Markdown file contains binary data.");
            }
        } catch (CharacterCodingException e) {
            throw unsupported("Markdown files must be UTF-8 encoded text.");
        }
    }

    private static String extensionOf(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot < 0 ? "" : filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static boolean startsWith(byte[] content, byte[] prefix) {
        if (content.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (content[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static InvalidRequestException unsupported(String message) {
        return new InvalidRequestException("UNSUPPORTED_DOCUMENT_TYPE", message);
    }
}
