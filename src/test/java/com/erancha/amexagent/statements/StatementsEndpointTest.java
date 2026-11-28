package com.erancha.amexagent.statements;

import static com.erancha.amexagent.card.infra.LlmConfiguration.E2E_PROFILE;
import static org.assertj.core.api.Assertions.assertThat;

import com.erancha.amexagent.auth.TestTokens;
import com.erancha.amexagent.card.infra.PdfStatementParserTest;
import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.FileSystemUtils;
import org.springframework.util.unit.DataSize;
import org.springframework.web.client.RestClient;

/**
 * Verifies the statements page and its API over real HTTP with auth on: the page and the auth
 * config are open while the API needs the person's own Google token, an upload lands in that
 * person's folder under the download name of its content's month whatever it was called and is
 * listed to them alone, a path in the upload's name reaches no other folder, a listed file can be
 * deleted, and each refusal (not a PDF, month already loaded, oversized, deleting an unlisted
 * file) is a problem document naming the cause.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles(E2E_PROFILE)
class StatementsEndpointTest {
  private static final String USER = "1000";
  private static final String OTHER_USER = "2000";
  private static Path statements;

  @DynamicPropertySource
  static void statementsDir(DynamicPropertyRegistry registry) throws IOException {
    statements = Files.createTempDirectory("statements");
    registry.add("APP_STATEMENTS_DIR", statements::toString);
    TestTokens.register(registry);
  }

  @Autowired RestClient.Builder builder;
  @LocalServerPort int port;
  @Value("${spring.servlet.multipart.max-file-size}") DataSize maxFileSize;

  @BeforeEach
  void emptyFolder() throws IOException {
    FileSystemUtils.deleteRecursively(statements);
    Files.createDirectory(statements);
  }

  private RestClient client() {
    return builder.clone().baseUrl("http://localhost:" + port).build();
  }

  private static String bearer(String sub) {
    return "Bearer " + TestTokens.pageToken(sub);
  }

  private ResponseEntity<String> list() {
    return list(bearer(USER));
  }

  private ResponseEntity<String> list(String authorization) {
    RestClient.RequestHeadersSpec<?> request = client().get().uri("/api/statements");
    if (authorization != null) {
      request = request.header("Authorization", authorization);
    }
    return request.retrieve().onStatus(status -> true, (req, res) -> {}).toEntity(String.class);
  }

  private ResponseEntity<String> upload(String fileName, byte[] content) {
    return upload(bearer(USER), fileName, content);
  }

  private ResponseEntity<String> upload(String authorization, String fileName, byte[] content) {
    MultipartBodyBuilder parts = new MultipartBodyBuilder();
    parts.part("file", content).filename(fileName).contentType(MediaType.APPLICATION_PDF);
    RestClient.RequestBodySpec request = client().post().uri("/api/statements")
        .contentType(MediaType.MULTIPART_FORM_DATA);
    if (authorization != null) {
      request = request.header("Authorization", authorization);
    }
    return request.body(parts.build()).retrieve().onStatus(status -> true, (req, res) -> {})
        .toEntity(String.class);
  }

  private ResponseEntity<String> delete(String fileName) {
    return client().delete().uri("/api/statements/{fileName}", fileName)
        .header("Authorization", bearer(USER)).retrieve()
        .onStatus(status -> true, (req, res) -> {}).toEntity(String.class);
  }

  private Path mine() {
    return statements.resolve(USER);
  }

  private static byte[] statement() throws IOException {
    return Files.readAllBytes(PdfStatementParserTest.FIXTURE);
  }

  @Test
  void page_andAuthConfig_arePublic() {
    ResponseEntity<String> page = client().get().uri("/statements.html").retrieve()
        .toEntity(String.class);
    assertThat(page.getHeaders().getContentType()).isEqualTo(MediaType.TEXT_HTML);
    assertThat(page.getBody()).contains("/api/statements").contains("/api/auth/config");
    ResponseEntity<String> config = client().get().uri("/api/auth/config").retrieve()
        .toEntity(String.class);
    assertThat(config.getBody()).isEqualTo("{\"clientId\":\"" + TestTokens.PAGE_CLIENT_ID + "\"}");
  }

  @Test
  void landingStylesAndIcon_areServedOpen() throws IOException {
    ResponseEntity<byte[]> css = client().get().uri("/landing.css").retrieve()
        .toEntity(byte[].class);
    assertThat(css.getHeaders().getContentType().isCompatibleWith(MediaType.valueOf("text/css")))
        .isTrue();
    assertThat(css.getBody())
        .isEqualTo(Files.readAllBytes(Path.of("src/test/resources/static/landing.css")));
    ResponseEntity<String> icon = client().get().uri("/favicon.svg").retrieve()
        .toEntity(String.class);
    assertThat(icon.getHeaders().getContentType()).isEqualTo(MediaType.valueOf("image/svg+xml"));
    assertThat(icon.getBody()).startsWith("<svg");
    // A browser checks each file again on every load, so an edited icon or style shows at once.
    ResponseEntity<String> page = client().get().uri(StatementsEndpoint.PAGE).retrieve()
        .toEntity(String.class);
    for (ResponseEntity<?> file : List.of(page, css, icon)) {
      assertThat(file.getHeaders().getCacheControl()).isEqualTo("no-cache");
    }
  }

  @Test
  void api_withoutOrWithAnothersToken_is401NamingSignIn() throws IOException {
    for (String authorization : new String[] {null, "Basic abc",
        "Bearer " + TestTokens.callerToken(USER), "Bearer nope"}) {
      ResponseEntity<String> refused = list(authorization);
      assertThat(refused.getStatusCode().value()).as(String.valueOf(authorization)).isEqualTo(401);
      assertThat(refused.getHeaders().getFirst("WWW-Authenticate")).isEqualTo("Bearer");
      assertThat(refused.getHeaders().getContentType())
          .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
      assertThat(refused.getBody()).contains("Sign in with Google");
      assertThat(problem(refused, "$.type")).isEqualTo("not-signed-in");
    }
    assertThat(upload(null, "2026-10.pdf", statement()).getStatusCode().value()).isEqualTo(401);
    assertThat(statements).isEmptyDirectory();
  }

  @Test
  void upload_statement_landsInThePersonsFolderAndIsListedToThemAlone() throws IOException {
    assertThat(list().getBody()).isEqualTo("[]");
    ResponseEntity<String> created = upload("my statement.pdf", statement());
    assertThat(created.getStatusCode().value()).isEqualTo(201);
    assertThat(created.getBody()).contains("\"fileName\":\"2026-10.pdf\"");
    assertThat(Files.readAllBytes(mine().resolve("2026-10.pdf"))).isEqualTo(statement());
    assertThat(list().getBody()).contains("\"fileName\":\"2026-10.pdf\"")
        .contains("\"sizeBytes\":" + statement().length);
    assertThat(list(bearer(OTHER_USER)).getBody()).as("another person's list").isEqualTo("[]");
  }

  @Test
  void upload_sameMonthTwice_isRefusedNamingTheFile() throws IOException {
    upload("2026-10.pdf", statement());
    ResponseEntity<String> again = upload("2026-10.pdf", statement());
    assertThat(again.getStatusCode().value()).isEqualTo(400);
    assertThat(again.getBody()).contains("2026-10.pdf already covers 2026-10");
    assertThat(problem(again, "$.type")).isEqualTo("month-covered");
    assertThat(problem(again, "$.month")).isEqualTo("2026-10");
    assertThat(problem(again, "$.file")).isEqualTo("2026-10.pdf");
  }

  @Test
  void upload_pathTraversalName_landsInTheFolderOnly() throws IOException {
    ResponseEntity<String> created = upload("../../etc/x.pdf", statement());
    assertThat(created.getStatusCode().value()).isEqualTo(201);
    assertThat(mine().toFile().list()).containsExactly("2026-10.pdf");
    assertThat(statements.toFile().list()).containsExactly(USER);
    assertThat(statements.resolve("x.pdf")).doesNotExist();
  }

  @Test
  void upload_notAPdf_isRefused() {
    ResponseEntity<String> refused =
        upload("2026-10.pdf", "<html>".getBytes(StandardCharsets.UTF_8));
    assertThat(refused.getStatusCode().value()).isEqualTo(400);
    assertThat(refused.getHeaders().getContentType())
        .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
    assertThat(refused.getBody()).contains("2026-10.pdf is not a PDF file");
    assertThat(problem(refused, "$.type")).isEqualTo("not-a-pdf");
    assertThat(problem(refused, "$.file")).isEqualTo("2026-10.pdf");
    assertThat(statements).as("a refused upload creates no folder").isEmptyDirectory();
  }

  @Test
  void upload_overTheSizeLimit_is413() {
    byte[] content = new byte[(int) maxFileSize.toBytes() + 1024];
    Arrays.fill(content, (byte) ' ');
    System.arraycopy("%PDF-".getBytes(StandardCharsets.US_ASCII), 0, content, 0, 5);
    ResponseEntity<String> refused = upload("2026-10.pdf", content);
    assertThat(refused.getStatusCode().value()).isEqualTo(413);
    assertThat(refused.getBody()).contains("upload limit");
    assertThat(problem(refused, "$.type")).isEqualTo("file-too-large");
    assertThat(statements).isEmptyDirectory();
  }

  @Test
  void delete_listedStatement_isRemovedFromTheFolder() throws IOException {
    Files.createDirectories(mine());
    Files.copy(PdfStatementParserTest.FIXTURE, mine().resolve("2026-09.pdf"));
    assertThat(delete("2026-09.pdf").getStatusCode().value()).isEqualTo(204);
    assertThat(mine()).isEmptyDirectory();
    assertThat(list().getBody()).isEqualTo("[]");
  }

  @Test
  void delete_unlistedFile_isRefused() {
    ResponseEntity<String> refused = delete("2026-10.pdf");
    assertThat(refused.getStatusCode().value()).isEqualTo(400);
    assertThat(refused.getBody()).contains("2026-10.pdf is not a loaded statement");
    assertThat(problem(refused, "$.type")).isEqualTo("no-such-statement");
    assertThat(problem(refused, "$.file")).isEqualTo("2026-10.pdf");
  }

  @Test
  void upload_notAStatement_isUnreadableNamingTheFileButNotTheParseError() {
    ResponseEntity<String> refused =
        upload("2026-10.pdf", "%PDF-1.7 truncated".getBytes(StandardCharsets.US_ASCII));
    assertThat(refused.getStatusCode().value()).isEqualTo(400);
    assertThat(problem(refused, "$.type")).isEqualTo("unreadable-statement");
    assertThat(problem(refused, "$.file")).isEqualTo("2026-10.pdf");
    assertThat(problem(refused, "$.detail").toString()).startsWith("2026-10.pdf is not a readable");
    assertThat(refused.getBody()).as("only the detail carries the parse error")
        .doesNotContain("\"reason\"");
  }

  @Test
  void upload_whileAFolderFileIsUnreadable_isFolderUnusableNamingThatFile() throws IOException {
    Files.createDirectories(mine());
    Files.writeString(mine().resolve("bad.pdf"), "not a pdf");
    ResponseEntity<String> refused = upload("2026-10.pdf", statement());
    assertThat(refused.getStatusCode().value()).isEqualTo(400);
    assertThat(problem(refused, "$.type")).isEqualTo("folder-unusable");
    assertThat(problem(refused, "$.file")).isEqualTo("bad.pdf");
  }

  @Test
  void aFolderFailure_is500WithoutItsServerPaths() throws IOException {
    Files.createDirectories(mine());
    Files.createSymbolicLink(mine().resolve("gone.pdf"), mine().resolve("nowhere.pdf"));
    ResponseEntity<String> failed = list();
    assertThat(failed.getStatusCode().value()).isEqualTo(500);
    assertThat(problem(failed, "$.status")).isEqualTo(500);
    assertThat(failed.getBody()).as("the cause stays in the log")
        .doesNotContain("detail").doesNotContain(statements.toString());
  }

  @Test
  void aRefusal_carriesNoInstance() {
    ResponseEntity<String> refused = upload("x.pdf", "not a pdf".getBytes());
    assertThat(problem(refused, "$.type")).isEqualTo("not-a-pdf");
    assertThat(refused.getBody()).doesNotContain("instance");
    assertThat(list(null).getBody()).doesNotContain("instance");
  }

  @Test
  void upload_withoutAFilePart_isBadUpload() {
    MultipartBodyBuilder parts = new MultipartBodyBuilder();
    parts.part("other", "x");
    ResponseEntity<String> refused = client().post().uri("/api/statements")
        .header("Authorization", bearer(USER)).contentType(MediaType.MULTIPART_FORM_DATA)
        .body(parts.build()).retrieve().onStatus(status -> true, (req, res) -> {})
        .toEntity(String.class);
    assertThat(refused.getStatusCode().value()).isEqualTo(400);
    assertThat(problem(refused, "$.type")).isEqualTo("bad-upload");
  }

  @Test
  void everyRefusalTypeIsDocumented() throws IOException {
    String doc = Files.readString(Path.of("docs/api.md"));
    for (String type : new String[] {"not-a-pdf", "unreadable-statement", "month-covered",
        "folder-unusable", "no-such-statement", "file-too-large", "bad-upload",
        "not-signed-in"}) {
      assertThat(doc).contains("`" + type + "`");
    }
  }

  private static Object problem(ResponseEntity<String> response, String path) {
    return JsonPath.read(response.getBody(), path);
  }
}
