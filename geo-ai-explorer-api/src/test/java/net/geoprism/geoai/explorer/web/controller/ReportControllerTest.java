package net.geoprism.geoai.explorer.web.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import net.geoprism.geoai.explorer.core.model.ReportFile;
import net.geoprism.geoai.explorer.core.model.ReportFormat;
import net.geoprism.geoai.explorer.core.model.ReportSelection;
import net.geoprism.geoai.explorer.core.service.AsyncJobService;
import net.geoprism.geoai.explorer.core.service.ReportService;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs {@link ReportController} with the real job service, and a mocked
 * {@link ReportService}.
 */
@ExtendWith(MockitoExtension.class)
public class ReportControllerTest
{
  private static final String BASE_URL  = "/api/report/generate";

  private static final String SELECTION = "{\"templateId\":\"BASIC\",\"projectId\":1}";

  private static final byte[] CONTENT   = new byte[] { 1, 2, 3 };

  @Mock
  private ReportService       service;

  private AsyncJobService     jobs;

  private MockMvc             mockMvc;

  @BeforeEach
  public void setUp()
  {
    this.jobs = new AsyncJobService();

    ReportController controller = new ReportController();
    ReflectionTestUtils.setField(controller, "service", service);
    ReflectionTestUtils.setField(controller, "jobs", jobs);

    this.mockMvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new ExceptionHandlerAdvice()).build();
  }

  @AfterEach
  public void tearDown()
  {
    this.jobs.shutdown();
  }

  private void assertGenerates(String query, ReportFormat format, String contentType, String filename) throws Exception
  {
    when(service.generate(any(ReportSelection.class), eq(format))).thenReturn(new ReportFile(format, CONTENT));

    String response = mockMvc.perform(post(BASE_URL + "/start" + query).contentType(MediaType.APPLICATION_JSON).content(SELECTION)) //
        .andExpect(status().isAccepted()) //
        .andReturn().getResponse().getContentAsString();

    String jobId = JsonMapper.shared().readTree(response).get("jobId").asString();

    long deadline = System.currentTimeMillis() + 5000;
    while (!this.jobs.getStatus(jobId).getStatus().equals("SUCCEEDED") && System.currentTimeMillis() < deadline)
    {
      Thread.sleep(10);
    }

    // The file is left out of the status payload
    mockMvc.perform(get(BASE_URL + "/status/" + jobId)) //
        .andExpect(jsonPath("$.status").value("SUCCEEDED")) //
        .andExpect(jsonPath("$.result").isEmpty());

    mockMvc.perform(get(BASE_URL + "/result/" + jobId)) //
        .andExpect(status().isOk()) //
        .andExpect(content().contentType(contentType)) //
        .andExpect(header().string("Content-Disposition", "attachment; filename=\"" + filename + "\"")) //
        .andExpect(content().bytes(CONTENT));
  }

  @Test
  public void testGenerate_DefaultsToPdf() throws Exception
  {
    assertGenerates("", ReportFormat.PDF, "application/pdf", "report.pdf");
  }

  @Test
  public void testGenerate_Docx() throws Exception
  {
    assertGenerates("?format=docx", ReportFormat.DOCX, "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "report.docx");
  }

  @Test
  public void testGenerate_UnsupportedFormat() throws Exception
  {
    String message = mockMvc.perform(post(BASE_URL + "/start?format=rtf").contentType(MediaType.APPLICATION_JSON).content(SELECTION)) //
        .andExpect(status().isBadRequest()) //
        .andReturn().getResponse().getContentAsString();

    assertEquals("Unsupported report format [rtf]", message);
    verifyNoInteractions(service);
  }
}
