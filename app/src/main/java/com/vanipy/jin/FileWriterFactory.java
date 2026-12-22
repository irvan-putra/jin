package com.vanipy.jin;

import java.io.File;
import java.io.IOException;
import java.io.Writer;

/**
 * Opens one of the app's own files for writing.
 *
 * <p>A seam, not an abstraction: a test cannot make a write to the app's own writable directory
 * fail, and a full disk is exactly the case the catches around those writes exist for. Production
 * uses {@link #REAL}; a test substitutes one that throws.
 */
public interface FileWriterFactory {

  Writer open(File f, boolean append) throws IOException;

  FileWriterFactory REAL = (f, append) -> new java.io.FileWriter(f, append);
}
