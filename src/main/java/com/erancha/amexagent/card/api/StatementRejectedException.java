package com.erancha.amexagent.card.api;

import java.util.Map;

/**
 * A statement offered for loading, or a delete of one, was refused. The type is a stable name the
 * statements page words in the person's language, the fields are the file or month that wording
 * names, and the message is the English cause for logs and curl.
 */
public class StatementRejectedException extends RuntimeException {
  public static final String NOT_A_PDF = "not-a-pdf";
  public static final String UNREADABLE_STATEMENT = "unreadable-statement";
  public static final String MONTH_COVERED = "month-covered";
  public static final String FOLDER_UNUSABLE = "folder-unusable";
  public static final String NO_SUCH_STATEMENT = "no-such-statement";
  public static final String BAD_UPLOAD = "bad-upload";

  private final String type;
  private final Map<String, String> fields;

  public StatementRejectedException(String type, String message, Map<String, String> fields) {
    this(type, message, fields, null);
  }

  public StatementRejectedException(String type, String message, Map<String, String> fields,
      Throwable cause) {
    super(message, cause);
    this.type = type;
    this.fields = Map.copyOf(fields);
  }

  public String type() {
    return type;
  }

  public Map<String, String> fields() {
    return fields;
  }
}
