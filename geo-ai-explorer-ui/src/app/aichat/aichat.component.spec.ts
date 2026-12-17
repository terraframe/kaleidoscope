/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
import { Meta } from '@angular/platform-browser';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpTestingController } from '@angular/common/http/testing';

import { AichatComponent } from './aichat.component';
import { ReportService } from '../service/report.service';
import { provideTestApp } from '../testing/test-providers';
import { ChatMessage, Fact, Project } from '../models/chat.model';
import { Confirmation } from '@openng/optimus-ui/api';
import { apiBase } from '../service/url.util';
import { Store } from '@ngrx/store';
import { ExplorerActions } from '../state/explorer.state';
import { TEMPLATES } from '../testing/report-templates.fixture';
import { By } from '@angular/platform-browser';
import { ReportSetupComponent } from './report-setup/report-setup.component';
import { Tooltip } from '@openng/optimus-ui/tooltip';

const PROJECTS: Project[] = [
  { id: 1, name: 'Upper Guadalupe River GRR' },
  { id: 2, name: 'Lower Mississippi Levee Assessment' },
];

const FACTS: Fact[] = [
  {
    id: 101,
    projectId: 1,
    projectName: 'Upper Guadalupe River GRR',
    name: 'Population in the 1% floodplain',
    description: 'Census population inside the 1% floodplain.',
    text: 'About 42,180 people.',
    statements: ['SELECT (SUM(?pop) AS ?total) WHERE { }'],
  },
  {
    id: 102,
    projectId: 1,
    projectName: 'Upper Guadalupe River GRR',
    name: 'Schools at risk of flooding',
    description: 'Schools in leveed areas.',
    text: '14 schools.',
    statements: [],
  },
  {
    id: 201,
    projectId: 2,
    projectName: 'Lower Mississippi Levee Assessment',
    name: 'Leveed area real property value',
    description: 'Real property protected by the levee system.',
    text: 'About $2.1B.',
    statements: [],
  },
];

describe('AichatComponent', () => {
  let component: AichatComponent;
  let fixture: ComponentFixture<AichatComponent>;
  let http: HttpTestingController;

  /** Lets pending promise callbacks run (the app is zoneless, so whenStable doesn't wait for them). */
  const settle = () => new Promise((resolve) => setTimeout(resolve));

  /** Answers the component's project and fact requests with the fixtures above. */
  async function flushProjectsAndFacts(): Promise<void> {
    http.expectOne(apiBase() + 'api/projects').flush(PROJECTS);
    await settle();

    for (const project of PROJECTS) {
      http.expectOne(apiBase() + 'api/facts/' + project.id).flush(FACTS.filter((f) => f.projectId === project.id));
    }

    await settle();
  }

  /** Starts a report chat with a template and project picked, as the setup panel would. */
  function startReport(templateId: string | null = 'PLAN_EVAL_234', projectId: number | null = 1) {
    component.newConversation(true, 'report');
    const report = component.activeReport!;
    report.templateId = templateId;
    report.projectId = projectId;
    component.saveConversations();

    return report;
  }

  /** The report setup panel, once rendered. */
  function reportSetup(): ReportSetupComponent {
    return fixture.debugElement.query(By.directive(ReportSetupComponent)).componentInstance;
  }

  beforeEach(async () => {
    localStorage.clear();

    await TestBed.configureTestingModule({
      imports: [AichatComponent],
      providers: provideTestApp(),
    }).compileComponents();

    http = TestBed.inject(HttpTestingController);
    // Templates come with the app's configuration, which the explorer loads.
    TestBed.inject(Store).dispatch(
      ExplorerActions.setConfiguration({ styles: {}, layers: [], reportTemplates: TEMPLATES })
    );
    fixture = TestBed.createComponent(AichatComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();

    await flushProjectsAndFacts();
  });

  it('takes report templates from the configuration', () => {
    expect(component.templates.map((t) => t.id)).toEqual(TEMPLATES.map((t) => t.id));
  });

  it('loads projects and their facts from the server', () => {
    expect(component.projects).toEqual(PROJECTS);
    expect(component.facts.map((f) => f.id)).toEqual([101, 102, 201]);
    expect(component.factGroups.map((g) => g.projectName)).toEqual(PROJECTS.map((p) => p.name));
  });

  it('deletes a fact on the server and removes it from reports', async () => {
    const report = startReport();
    const section = TEMPLATES.find((t) => t.id === 'PLAN_EVAL_234')!.sections[0];
    report.factIds = [101];
    report.sectionFacts = { [section.name]: [101] };

    const confirm = spyOn((component as any).confirmationService, 'confirm').and.callFake((options: any) =>
      options.accept()
    );
    component.deleteFact(new Event('click'), component.facts[0]);

    expect(confirm).toHaveBeenCalled();
    const req = http.expectOne(apiBase() + 'api/facts/101');
    expect(req.request.method).toBe('DELETE');
    req.flush('Deleted Successfully');
    await settle();

    expect(component.facts.map((f) => f.id)).toEqual([102, 201]);
    expect(report.factIds).toEqual([]);
    expect(report.sectionFacts[section.name]).toEqual([]);
  });

  describe('Save to', () => {
    const message = { text: 'About 42,180 people.', statements: ['SELECT 1'] } as any;

    const saveRequestBody = () => {
      component.fact!.name = 'Population';
      component.fact!.description = 'People in the floodplain.';
      component.saveFact();
      const req = http.expectOne(apiBase() + 'api/facts');
      return req.request.body;
    };

    it('defaults to the first project and saves the fact to it', () => {
      component.createFact(new Event('click'), message);

      expect(component.factProject).toEqual({ id: 1, name: 'Upper Guadalupe River GRR' });
      expect(component.factCreatesProject).toBeFalse();
      expect(saveRequestBody()).toEqual(jasmine.objectContaining({ projectId: 1, projectName: '' }));
    });

    it('offers to create a project only when no project has the typed name', () => {
      component.searchFactProjects('levee');
      expect(component.factProjectSuggestions).toEqual([
        { id: 2, name: 'Lower Mississippi Levee Assessment' },
        { id: null, name: 'levee' },
      ]);

      component.searchFactProjects('upper guadalupe river grr');
      expect(component.factProjectSuggestions).toEqual([{ id: 1, name: 'Upper Guadalupe River GRR' }]);
    });

    it('creates a project from a typed name that matches none', () => {
      component.createFact(new Event('click'), message);
      component.factProjectChoice = '  Kerr Dam ';

      expect(component.factCreatesProject).toBeTrue();
      expect(saveRequestBody()).toEqual(jasmine.objectContaining({ projectId: null, projectName: 'Kerr Dam' }));
    });

    it('uses the existing project when the typed name matches one', () => {
      component.createFact(new Event('click'), message);
      component.factProjectChoice = 'lower mississippi levee assessment';

      expect(component.factCreatesProject).toBeFalse();
      expect(saveRequestBody()).toEqual(jasmine.objectContaining({ projectId: 2, projectName: '' }));
    });

    it('does not save without a project', () => {
      component.createFact(new Event('click'), message);
      component.factProjectChoice = '  ';

      component.saveFact();
      http.expectNone(apiBase() + 'api/facts');
    });
  });

  it('edits a fact name and description without changing its query', async () => {
    const original = component.facts[0];
    component.editFact(new Event('click'), original);

    expect(component.visible).toBeTrue();
    component.fact!.name = 'Renamed';
    component.fact!.description = 'New description';
    expect(original.name).not.toBe('Renamed');

    component.saveFact();
    const req = http.expectOne(apiBase() + 'api/facts');
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ ...original, name: 'Renamed', description: 'New description' });
    req.flush(req.request.body);
    await settle();

    expect(component.visible).toBeFalse();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  it('creates a report generation chat from the chooser', () => {
    component.toggleChatTypeChooser();
    component.newConversation(true, 'report');

    expect(component.isReportChat).toBeTrue();
    expect(component.activeConversation?.title).toBe('New report');
    expect(component.activeReport).toEqual({
      templateId: null,
      projectId: null,
      factIds: [],
      sectionFacts: {},
      sectionNotes: {},
    });
    expect(component.choosingChatType).toBeFalse();
  });

  it('keeps chat type and report selection across reloads', () => {
    const report = startReport();
    report.sectionNotes = { Introduction: 'Use the 2023 price level throughout.' };
    component.saveConversations();
    const id = component.activeConversationId;

    const reloaded = TestBed.createComponent(AichatComponent).componentInstance;

    expect(reloaded.activeConversationId).toBe(id);
    expect(reloaded.isReportChat).toBeTrue();
    expect(reloaded.activeReport?.templateId).toBe('PLAN_EVAL_234');
    expect(reloaded.activeReport?.projectId).toBe(1);
    expect(reloaded.activeReport?.sectionNotes).toEqual({ Introduction: 'Use the 2023 price level throughout.' });
  });

  it('shows the setup panel for report chats and saves its changes', () => {
    startReport(null, null);
    fixture.detectChanges();

    const setup = reportSetup();
    expect(setup.report).toBe(component.activeReport!);
    expect(setup.facts).toBe(component.facts);

    setup.selectTemplate('PLAN_EVAL_234');

    const reloaded = TestBed.createComponent(AichatComponent).componentInstance;
    expect(reloaded.activeReport?.templateId).toBe('PLAN_EVAL_234');

    component.newConversation(true, 'exploration');
    fixture.detectChanges();
    expect(fixture.debugElement.query(By.directive(ReportSetupComponent))).toBeNull();
  });

  it('generates only once a template and project are picked, and keeps the draft', () => {
    const report = startReport(null, null);
    component.message = 'half-typed question';
    // Never settles, so the test does not start a download
    const generate = spyOn(TestBed.inject(ReportService), 'generate').and.returnValue(new Promise<Blob>(() => {}));

    component.generateReport('docx');
    expect(generate).not.toHaveBeenCalled();

    // A project that no longer exists counts as none
    report.templateId = 'PLAN_EVAL_234';
    report.projectId = 999;
    component.generateReport('docx');
    expect(generate).not.toHaveBeenCalled();

    report.projectId = 1;
    component.generateReport('docx');

    expect(generate).toHaveBeenCalledTimes(1);
    expect(generate.calls.mostRecent().args[0].templateId).toBe('PLAN_EVAL_234');
    expect(generate.calls.mostRecent().args[1]).toBe('docx');
    expect(component.message).toBe('half-typed question');
    // Busy while the report is generated, which disables Generate
    expect(component.loading).toBeTrue();
    component.generateReport('docx');
    expect(generate).toHaveBeenCalledTimes(1);
  });

  it('renders a fact card answer as markdown and opens its full query in a dialog', () => {
    const fact = component.facts[0];
    fact.text = 'About **42,180** people.';
    component.setActiveSidebarTab('facts');
    component.toggleFactDetails(fact);
    fixture.detectChanges();

    const card: HTMLElement = fixture.nativeElement.querySelector('.fact-card');
    expect(card.querySelector('.fact-text strong')!.textContent).toBe('42,180');

    (card.querySelector('.fact-statements') as HTMLElement).click();

    expect(component.queryVisible).toBeTrue();
    expect(component.queryFact).toBe(fact);
    expect(component.expandedFactId).toBe(fact.id!);
  });

  it('explores for facts in a new chat that saves to the report project', () => {
    startReport('PLAN_EVAL_234', 2);
    component.exploreForFacts(2);

    expect(component.isReportChat).toBeFalse();
    component.createFact(new Event('click'), { text: 'x', statements: [] } as any);
    expect(component.factProject).toEqual({ id: 2, name: 'Lower Mississippi Levee Assessment' });
  });

  it('adds a project created in the setup panel to the list', () => {
    component.onProjectCreated({ id: 3, name: 'Kerr Dam' });

    expect(component.projects.map((p) => p.id)).toEqual([3, 1, 2]);
  });

  it('has no add-to-report controls on Facts tab cards', () => {
    component.newConversation(true, 'report');
    component.setActiveSidebarTab('facts');
    fixture.detectChanges();

    const card: HTMLElement = fixture.nativeElement.querySelector('.fact-card');

    const titles = Array.from(card.querySelectorAll('.query-action')).map((a) => a.getAttribute('title'));
    expect(titles).toEqual(['Edit fact', 'Delete fact']);
  });

  it('offers Save as Fact only on system answers that have query statements', () => {
    const conversation = component.activeConversation!;
    conversation.messages = [
      { id: 'u', sender: 'user', text: 'q', mappable: false, purpose: 'standard', statements: ['SELECT 1'] },
      { id: 'a', sender: 'system', text: 'no query', mappable: false, purpose: 'standard', statements: [] },
      {
        id: 'b',
        sender: 'system',
        text: 'with query',
        mappable: false,
        purpose: 'standard',
        statements: ['SELECT ?s'],
      },
    ];
    (component as any).refreshRenderedMessages();
    fixture.detectChanges();

    const buttons = Array.from<HTMLElement>(
      fixture.nativeElement.querySelectorAll('.mappable-actions p-button')
    ).filter((b) => b.textContent?.includes('Save as Fact'));

    expect(buttons.length).toBe(1);
    expect(buttons[0].closest('.message')!.id).toBe(component.chatMessageElementId('b'));
  });

  describe('Apply to report setup', () => {
    const sections = () => TEMPLATES.find((t) => t.id === 'PLAN_EVAL_234')!.sections;

    function proposalMessage(): ChatMessage {
      return {
        id: 'p',
        sender: 'system',
        text: 'Here is a first pass.',
        mappable: false,
        purpose: 'standard',
        statements: [],
        reportSelection: {
          templateId: 'PLAN_EVAL_234',
          projectId: 1,
          factIds: [101, 102],
          sectionFacts: { [sections()[0].name]: [101, 102], [sections()[1].name]: [102] },
          sectionNotes: { [sections()[1].name]: 'Use 2023 price levels.' },
        },
      };
    }

    function applyButtons(): HTMLElement[] {
      return Array.from<HTMLElement>(fixture.nativeElement.querySelectorAll('.mappable-actions p-button')).filter((b) =>
        b.textContent?.includes('Apply to report setup')
      );
    }

    it('is offered only on report chat answers that carry a proposal', () => {
      startReport();
      component.activeConversation!.messages = [
        proposalMessage(),
        { id: 'n', sender: 'system', text: 'No proposal.', mappable: false, purpose: 'standard', statements: [] },
      ];
      (component as any).refreshRenderedMessages();
      fixture.detectChanges();

      expect(applyButtons().length).toBe(1);
      expect(applyButtons()[0].closest('.message')!.id).toBe(component.chatMessageElementId('p'));
    });

    it('applies a proposal to an empty setup without asking, as a copy', () => {
      const report = startReport(null, null);
      const message = proposalMessage();
      const confirm = spyOn((component as any).confirmationService, 'confirm');

      component.applyReportSelection(new Event('click'), message);

      expect(confirm).not.toHaveBeenCalled();
      expect(report).toEqual(message.reportSelection!);

      // Editing the setup afterwards leaves the proposal as it was
      report.sectionFacts[sections()[0].name].pop();
      expect(message.reportSelection!.sectionFacts[sections()[0].name]).toEqual([101, 102]);
    });

    it('asks before replacing assignments the user made', () => {
      const report = startReport();
      report.factIds = [201];
      report.sectionFacts = { [sections()[2].name]: [201] };

      const confirm = spyOn((component as any).confirmationService, 'confirm');
      component.applyReportSelection(new Event('click'), proposalMessage());

      expect(confirm).toHaveBeenCalled();
      expect(report.factIds).toEqual([201]);

      (confirm.calls.mostRecent().args[0] as Confirmation).accept!();

      expect(report.factIds).toEqual([101, 102]);
      expect(report.sectionFacts[sections()[2].name]).toBeUndefined();
    });
  });

  describe('View on Map', () => {
    const MAP_STATEMENT = 'SELECT DISTINCT ?uri ?type ?code ?label ?wkt WHERE { }';

    const PAGE = {
      statement: MAP_STATEMENT,
      type: null,
      locations: [{ type: 'Feature', properties: { uri: 'u1' } }],
      limit: 100,
      offset: 0,
      count: 1,
    };

    function setMessages(messages: any[]): void {
      component.activeConversation!.messages = messages;
      (component as any).refreshRenderedMessages();
      fixture.detectChanges();
    }

    function mapButtons(): HTMLElement[] {
      return Array.from<HTMLElement>(fixture.nativeElement.querySelectorAll('.mappable-actions p-button')).filter((b) =>
        b.textContent?.includes('View on Map')
      );
    }

    it('is offered only for answers flagged mappable', () => {
      setMessages([
        { id: 'a', sender: 'system', text: 'plain', mappable: false, purpose: 'standard', statements: ['SELECT 1'] },
        {
          id: 'b',
          sender: 'system',
          text: 'auditable',
          mappable: true,
          purpose: 'standard',
          statements: ['SELECT 1'],
          mapStatement: MAP_STATEMENT,
        },
      ]);

      expect(mapButtons().length).toBe(1);
      expect(mapButtons()[0].closest('.message')!.id).toBe(component.chatMessageElementId('b'));
    });

    it('describes what the map shows in the button tooltip', () => {
      const message = {
        sender: 'system',
        mappable: true,
        purpose: 'standard',
        statements: ['SELECT 1'],
        mapStatement: MAP_STATEMENT,
      };
      setMessages([
        { ...message, id: 'a', text: 'described', mapDescription: 'Structures at risk under No Mitigation only.' },
        { ...message, id: 'b', text: 'older' },
      ]);

      const tooltip = (id: string): Tooltip =>
        fixture.debugElement
          .queryAll(By.directive(Tooltip))
          .find(
            (d) =>
              d.nativeElement.textContent?.includes('View on Map') &&
              d.nativeElement.closest('.message')?.id === component.chatMessageElementId(id)
          )!
          .injector.get(Tooltip);

      expect(tooltip('a').content).toBe('Structures at risk under No Mitigation only.');
      expect(tooltip('a').disabled).toBeFalse();
      expect(tooltip('b').disabled).toBeTrue();
    });

    it('saves the map statement with a fact', () => {
      component.createFact(new Event('click'), {
        text: 'x',
        statements: ['SELECT 1'],
        mapStatement: MAP_STATEMENT,
      } as any);

      expect(component.fact!.mapStatement).toBe(MAP_STATEMENT);
    });
  });

  it('shows facts grouped by project in the Facts tab', () => {
    component.setActiveSidebarTab('facts');
    fixture.detectChanges();

    const headings = Array.from<HTMLElement>(fixture.nativeElement.querySelectorAll('.fact-group-heading'));

    expect(headings.length).toBe(component.factGroups.length);
    expect(fixture.nativeElement.querySelectorAll('.fact-card').length).toBe(component.facts.length);
  });

  it('should hide the version when the server did not render one', () => {
    expect(component.appVersion).toBeNull();
    expect(fixture.nativeElement.querySelector('.sidebar-version')).toBeNull();
  });

  it('should show the version rendered into index.html by the server', () => {
    const meta = TestBed.inject(Meta);
    meta.addTag({ name: 'app-version', content: '1.2.3', 'data-build-time': '2026-10-28T23:00:11Z' });

    try {
      const versionFixture = TestBed.createComponent(AichatComponent);
      versionFixture.detectChanges();

      const element: HTMLElement = versionFixture.nativeElement.querySelector('.sidebar-version');
      expect(element.textContent?.trim()).toBe('v1.2.3');
      expect(element.title).toContain('Built ');
    } finally {
      meta.removeTag('name="app-version"');
    }
  });

  describe('saved conversations', () => {
    const URL = () => apiBase() + 'api/chat/conversations';
    const summary = (sessionId: string, title: string, type = 'EXPLORATION') => ({
      sessionId,
      title,
      type,
      createdDate: '2026-01-02T03:04:05Z',
    });
    const turn = (prompt: string, content: string) => [
      { type: 'USER', content: prompt, response: null, createdDate: '2026-01-02T03:04:05Z' },
      { type: 'AI', content, response: { content, statements: [] }, createdDate: '2026-01-02T03:04:05Z' },
    ];
    const titles = () => component.conversations.map((c) => c.title);
    const texts = () => component.activeConversation!.messages.map((m) => m.text);

    async function flushList(summaries: object[]): Promise<void> {
      http.expectOne({ method: 'GET', url: URL() }).flush(summaries);
      await settle();
    }

    /** Opens the page again, with what the last one left in localStorage. */
    function reload(): void {
      component = TestBed.createComponent(AichatComponent).componentInstance;
    }

    /** Asks a question and answers it. */
    async function ask(text: string, answer: string, displayText?: string): Promise<void> {
      component.sendMessage(text, displayText);
      http.expectOne(apiBase() + 'api/chat/prompt/start').flush({ jobId: 'j1' });
      await settle();
      http
        .match((r) => r.url.endsWith('/status/j1'))
        .forEach((r) => r.flush({ jobId: 'j1', status: 'SUCCEEDED', result: { content: answer, statements: [] } }));
      await settle();
    }

    it('lists the conversations saved on the server and loads one when it is opened', async () => {
      await flushList([summary('s1', 'Levees'), summary('s2', 'My report', 'REPORT')]);

      expect(titles()).toEqual(['New chat', 'Levees', 'My report']);
      expect(component.conversations[2].type).toBe('report');
      expect(component.conversations[2].report).toBeDefined();

      component.selectConversation(component.conversations[1].id);
      expect(component.loading).toBeTrue();

      http.expectOne(URL() + '/s1').flush(turn('How many?', 'There are 3'));
      await settle();

      expect(component.loading).toBeFalse();
      expect(texts()).toEqual(['How many?', 'There are 3']);
      expect(component.renderedMessages.length).toBe(2);
    });

    it('hides a conversation the server stops listing, and brings it back with its report setup', async () => {
      await flushList([summary('s1', 'My report', 'REPORT')]);
      component.conversations.find((c) => c.sessionId === 's1')!.report!.templateId = 'PLAN_EVAL_234';
      component.saveConversations();

      reload();
      await flushList([]);
      expect(titles()).toEqual(['New chat']);

      reload();
      expect(titles()).not.toContain('My report');
      await flushList([summary('s1', 'My report', 'REPORT')]);

      expect(component.conversations.find((c) => c.sessionId === 's1')!.report!.templateId).toBe('PLAN_EVAL_234');
    });

    it('keeps conversations when the list cannot be loaded', async () => {
      await flushList([summary('s1', 'Levees')]);

      reload();
      http.expectOne(URL()).flush('', { status: 500, statusText: 'Error' });
      await settle();

      expect(titles()).toContain('Levees');
    });

    it('keeps the copy in this browser when the server has fewer answers', async () => {
      await flushList([]);
      const conversation = component.activeConversation!;
      const message = { mappable: false, purpose: 'standard' as const, statements: [] };
      conversation.messages = [
        { ...message, id: 'u1', sender: 'user', text: 'old' },
        { ...message, id: 'a1', sender: 'system', text: 'old answer' },
        { ...message, id: 'u2', sender: 'user', text: 'new' },
        { ...message, id: 'a2', sender: 'system', text: 'new answer' },
      ];
      conversation.saved = true;

      component.selectConversation(conversation.id);
      http.expectOne(URL() + '/' + conversation.sessionId).flush(turn('new', 'new answer'));
      await settle();

      expect(texts()).toEqual(['old', 'old answer', 'new', 'new answer']);
    });

    it('marks a conversation saved after its first answer and sends the title it is shown under', async () => {
      await flushList([]);
      const conversation = component.activeConversation!;

      await ask('http://example.com/levee-1', 'It is a levee', 'Levee 1');
      await flushList([summary(conversation.sessionId, 'http://example.com/levee-1')]);

      const request = http.expectOne({ method: 'PUT', url: URL() + '/' + conversation.sessionId });
      expect(request.request.body).toEqual({ title: 'Levee 1' });
      expect(conversation.saved).toBeTrue();
      expect(texts()).toEqual(['http://example.com/levee-1', 'It is a levee']);
    });

    it('renames on the server, and goes back to the old title when that fails', async () => {
      await flushList([summary('s1', 'Levees')]);
      const conversation = component.conversations.find((c) => c.sessionId === 's1')!;

      component.startEditingConversationTitle(new Event('click'), conversation);
      component.editingConversationTitle = 'Dams';
      component.saveConversationTitle();

      const request = http.expectOne(URL() + '/s1');
      expect(request.request.method).toBe('PUT');
      expect(conversation.title).toBe('Dams');

      request.flush('', { status: 500, statusText: 'Error' });
      await settle();
      expect(conversation.title).toBe('Levees');
    });

    it('removes a conversation only once the server has deleted it', async () => {
      await flushList([summary('s1', 'Levees')]);
      const conversation = component.conversations.find((c) => c.sessionId === 's1')!;
      spyOn((component as any).confirmationService, 'confirm').and.callFake((options: any) => options.accept());
      const event = { stopPropagation: () => {}, currentTarget: null } as any;

      component.deleteConversation(event, conversation.id);
      http.expectOne({ method: 'DELETE', url: URL() + '/s1' }).flush('', { status: 500, statusText: 'Error' });
      await settle();
      expect(titles()).toContain('Levees');

      component.deleteConversation(event, conversation.id);
      http.expectOne({ method: 'DELETE', url: URL() + '/s1' }).flush(null, { status: 204, statusText: 'No Content' });
      await settle();
      expect(titles()).toEqual(['New chat']);
    });

    it('deletes a conversation again when its answer arrives after it was erased', async () => {
      await flushList([]);
      const sessionId = component.activeConversation!.sessionId;

      component.sendMessage('How many?');
      http.expectOne(apiBase() + 'api/chat/prompt/start').flush({ jobId: 'j1' });
      component.clear();
      http.expectOne({ method: 'DELETE', url: URL() + '/' + sessionId }).flush('', { status: 404, statusText: 'Not Found' });
      await settle();

      http
        .expectOne((r) => r.url.endsWith('/status/j1'))
        .flush({ jobId: 'j1', status: 'SUCCEEDED', result: { content: '3', statements: [] } });
      await settle();

      http.expectOne({ method: 'DELETE', url: URL() + '/' + sessionId });
      expect(component.activeConversation!.messages).toEqual([]);
    });
  });
});
