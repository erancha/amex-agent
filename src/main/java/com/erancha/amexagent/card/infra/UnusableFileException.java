package com.erancha.amexagent.card.infra;

/**
 * A file already in a person's folder cannot be used to look up a month: it does not parse, its
 * name disagrees with its content, or another file covers the same month. It names the file so the
 * statements page can say which one to delete.
 */
class UnusableFileException extends StatementFormatException {
  private final String fileName;

  UnusableFileException(String fileName, String message) {
    super(message);
    this.fileName = fileName;
  }

  UnusableFileException(String fileName, StatementFormatException cause) {
    super(cause.getMessage(), cause);
    this.fileName = fileName;
  }

  String fileName() {
    return fileName;
  }
}
