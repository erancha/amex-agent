package com.erancha.amexagent.statements;

import static com.erancha.amexagent.card.api.StatementRejectedException.BAD_UPLOAD;

import com.erancha.amexagent.auth.InvalidTokenException;
import com.erancha.amexagent.auth.Users;
import com.erancha.amexagent.card.api.StatementRejectedException;
import com.erancha.amexagent.card.api.StatementStore;
import com.erancha.amexagent.card.api.StoredStatement;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

/**
 * The HTTP edge of the statements page: lists the signed-in person's statement files, loads one
 * more from a multipart upload and deletes one by file name. The person is the Google ID token in
 * the Authorization header, issued to this agent's own client; without an acceptable one the
 * answer is 401. Every refusal is a problem document whose type names the refusal, whose fields
 * name the file or month, and whose detail gives the English cause. Multipart parsing is lazy
 * (application.yml), so an oversized upload fails inside this controller and gets the same
 * treatment.
 */
@RestController
@RequestMapping(StatementsEndpoint.API)
public class StatementsEndpoint {
  /** The statements page's path on the agent's base URL, served from static/statements.html. */
  public static final String PAGE = "/statements.html";
  /** The page's signed-out landing stylesheet and the tab's icon, static files beside it. */
  public static final List<String> PAGE_ASSETS = List.of("/landing.css", "/favicon.svg");
  public static final String API = "/api/statements";
  private static final Logger log = LoggerFactory.getLogger(StatementsEndpoint.class);
  private static final String AUTHORIZATION = "Authorization";
  private static final String NOT_SIGNED_IN = "not-signed-in";
  private static final String FILE_TOO_LARGE = "file-too-large";
  private final StatementStore store;
  private final Users users;
  private final DataSize maxFileSize;

  public StatementsEndpoint(StatementStore store, Users users,
      @Value("${spring.servlet.multipart.max-file-size}") DataSize maxFileSize) {
    this.store = store;
    this.users = users;
    this.maxFileSize = maxFileSize;
  }

  @GetMapping
  public List<StoredStatement> list(
      @RequestHeader(value = AUTHORIZATION, required = false) String authorization) {
    return store.list(users.onPage(authorization).sub());
  }

  @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  public StoredStatement add(
      @RequestHeader(value = AUTHORIZATION, required = false) String authorization,
      @RequestParam("file") MultipartFile file) throws IOException {
    if (file.getOriginalFilename() == null || file.getOriginalFilename().isEmpty()) {
      throw new StatementRejectedException(BAD_UPLOAD, "The multipart part 'file' has no file name",
          Map.of());
    }
    return store.add(users.onPage(authorization).sub(), file.getOriginalFilename(),
        file.getBytes());
  }

  @DeleteMapping("/{fileName}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void remove(
      @RequestHeader(value = AUTHORIZATION, required = false) String authorization,
      @PathVariable("fileName") String fileName) {
    store.remove(users.onPage(authorization).sub(), fileName);
  }

  @ExceptionHandler(InvalidTokenException.class)
  ResponseEntity<ProblemDetail> notSignedIn(InvalidTokenException e) {
    return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
        .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
        .body(problem(HttpStatus.UNAUTHORIZED, NOT_SIGNED_IN,
            "Sign in with Google to see your statements: " + e.getMessage(), Map.of()));
  }

  @ExceptionHandler(StatementRejectedException.class)
  ProblemDetail rejected(StatementRejectedException e) {
    return problem(HttpStatus.BAD_REQUEST, e.type(), e.getMessage(), e.fields());
  }

  @ExceptionHandler(MaxUploadSizeExceededException.class)
  ProblemDetail tooLarge(MaxUploadSizeExceededException e) {
    return problem(HttpStatus.CONTENT_TOO_LARGE, FILE_TOO_LARGE,
        "The file is larger than the " + maxFileSize.toMegabytes() + " MB upload limit", Map.of());
  }

  /** A request without a file in the multipart part named file, or one that is not multipart. */
  @ExceptionHandler({MissingServletRequestPartException.class,
      MissingServletRequestParameterException.class, MultipartException.class})
  ProblemDetail badUpload(Exception e) {
    return problem(HttpStatus.BAD_REQUEST, BAD_UPLOAD,
        "The request has no file in the multipart part 'file'", Map.of());
  }

  private static ProblemDetail problem(HttpStatus status, String type, String detail,
      Map<String, String> fields) {
    ProblemDetail problem = withoutInstance(ProblemDetail.forStatusAndDetail(status, detail));
    problem.setType(URI.create(type));
    fields.forEach(problem::setProperty);
    return problem;
  }

  /** The folder's message names server paths, so it stays in the log; the answer carries only
   * its status, which the page names. */
  @ExceptionHandler(UncheckedIOException.class)
  ProblemDetail folderFailure(UncheckedIOException e) {
    log.error("Statements folder failure", e);
    return withoutInstance(ProblemDetail.forStatus(HttpStatus.INTERNAL_SERVER_ERROR));
  }

  /**
   * Spring fills an unset instance with the request path; an empty one is left out of the JSON,
   * so this agent's problem documents carry the same fields as the other card agents'.
   */
  private static ProblemDetail withoutInstance(ProblemDetail problem) {
    problem.setInstance(URI.create(""));
    return problem;
  }
}
