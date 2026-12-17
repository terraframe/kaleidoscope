/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
import { Component, ElementRef, HostListener, ViewChild, inject, ChangeDetectionStrategy } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { CommonModule } from '@angular/common';
import { ButtonModule } from '@openng/optimus-ui/button';
import { TooltipModule } from '@openng/optimus-ui/tooltip';
import { ProgressSpinnerModule } from '@openng/optimus-ui/progressspinner';
import { Store } from '@ngrx/store';
import { combineLatest, Observable, Subscription } from 'rxjs';
import { v4 as uuidv4 } from 'uuid';
import { FontAwesomeModule } from '@fortawesome/angular-fontawesome';
import {
  faEraser,
  faUpRightAndDownLeftFromCenter,
  faUser,
  faPlus,
  faXmark,
  faPencil,
  faMapLocation,
  faFloppyDisk,
  faTrash,
  faBrain,
  faMagnifyingGlassChart,
  faFileLines,
  faLightbulb,
  faListCheck,
} from '@fortawesome/free-solid-svg-icons';

import { ChatService } from '../service/chat-service.service';
import { CachedPageResult, ExplorerCacheService } from '../service/explorer.cache.service';
import { parseText } from '../state/chat.state';
import { ChatMessage, Fact, Project, SavedConversation } from '../models/chat.model';
import { ErrorService } from '../service/error-service.service';
import {
  ExplorerActions,
  getReportTemplates,
  getWorkflowData,
  getWorkflowStep,
  WorkflowStep,
} from '../state/explorer.state';
import { ExplorerService } from '../service/explorer.service';
import { Meta } from '@angular/platform-browser';
import { GeoObject } from '../models/geoobject.model';
import { CachedExplorerPages, ExplorerSessionStateService } from '../service/explorer-session-state.service';
import { ReportService } from '../service/report.service';
import { ChatType, ReportFormat, ReportSelection, ReportTemplate } from '../models/report.model';

import { ConfirmationService, MenuItem, MessageService } from '@openng/optimus-ui/api';
import { Menu, MenuModule } from '@openng/optimus-ui/menu';
import { ConfirmDialogModule } from '@openng/optimus-ui/confirmdialog';
import { DialogModule } from '@openng/optimus-ui/dialog';
import { AutoCompleteModule } from '@openng/optimus-ui/autocomplete';
import { FactService } from '../service/fact.service';
import { ProjectService } from '../service/project.service';
import { renderMarkdown } from '../util/markdown.util';
import { ReportSetupComponent } from './report-setup/report-setup.component';
import { removeFactFromSelection } from './report-setup/report-selection.util';

/**
 * A conversation in the sidebar. Its title and messages are saved on the
 * server once its first question is answered. The rest (draft, report setup,
 * an answer still being written) only exists in this browser's localStorage,
 * which also keeps a copy of the messages.
 */
interface ChatConversation {
  id: string;
  title: string;
  sessionId: string;
  messages: ChatMessage[];
  draft: string;
  loading: boolean;
  createdAt: number;
  type: ChatType;
  /** Only set when type is 'report'. */
  report?: ReportSelection;
  /** True once the server is known to have this conversation. */
  saved?: boolean;
  /**
   * Set on a saved conversation the server no longer lists for this user: it
   * was deleted elsewhere, or belongs to another user of this browser. It is
   * hidden rather than removed, so its owner gets their report setup and
   * draft back when they log in again.
   */
  hidden?: boolean;
}

type SidebarTab = 'chat' | 'queries' | 'facts';

interface FactGroup {
  projectId: number;
  projectName: string;
  facts: Fact[];
}

/** Where the fact dialog will save a fact. `id` is null for a project the save will create. */
interface ProjectChoice {
  id: number | null;
  name: string;
}

interface RenderedChatMessage extends ChatMessage {
  renderedHtml: string;
}

@Component({
  selector: 'aichat',
  imports: [
    CommonModule,
    FormsModule,
    ButtonModule,
    ProgressSpinnerModule,
    FontAwesomeModule,
    TooltipModule,
    ConfirmDialogModule,
    DialogModule,
    AutoCompleteModule,
    MenuModule,
    ReportSetupComponent,
  ],
  providers: [ConfirmationService, FactService],
  templateUrl: './aichat.component.html',
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrl: './aichat.component.scss',
})
export class AichatComponent {
  /**
   * Number of user messages after which the UI suggests starting a new
   * conversation. Matches the server's HarnessHistory.MAX_MESSAGES (40
   * messages, i.e. 20 exchanges): past this point the oldest turns are no
   * longer sent to the agent.
   */
  readonly MAX_MESSAGES_PER_CONVERSATION = 20;

  private readonly STORAGE_KEY = 'aichat.conversations.v1';
  private readonly ACTIVE_CONVERSATION_STORAGE_KEY = 'aichat.activeConversationId.v1';
  private readonly ACTIVE_SIDEBAR_TAB_STORAGE_KEY = 'aichat.activeSidebarTab.v1';
  private readonly SIDEBAR_WIDTH_STORAGE_KEY = 'aichat.sidebarWidth.v1';
  private readonly minSidebarWidthPx = 280;
  private readonly maxSidebarWidthPx = 520;
  private readonly REPORT_CHAT_WIDTH_STORAGE_KEY = 'aichat.reportChatWidth.v1';
  private readonly minReportChatWidthPx = 340;
  /** Space the report setup column keeps when the chat column is widened. */
  private readonly minReportSetupWidthPx = 320;

  icon = faEraser;
  edit = faPencil;
  mapIcon = faMapLocation;
  public newConversationIcon = faPlus;
  public closeConversationIcon = faXmark;
  public saveQueryIcon = faFloppyDisk;
  public deleteQueryIcon = faTrash;
  public viewQueryIcon = faMapLocation;

  public messageUserIcon = faUser;
  public messageSenderIcon = faUpRightAndDownLeftFromCenter;
  public reasoningIcon = faBrain;
  public explorationChatIcon = faMagnifyingGlassChart;
  public reportChatIcon = faFileLines;
  public factIcon = faLightbulb;
  public applySelectionIcon = faListCheck;

  private store = inject(Store);

  workflowStep$: Observable<WorkflowStep> = this.store.select(getWorkflowStep);
  workflowData$: Observable<any> = this.store.select(getWorkflowData);
  onWorkflowStepChange: Subscription;
  onReportTemplatesChange: Subscription;

  public conversations: ChatConversation[] = [];
  /** Kept in localStorage but not shown; see ChatConversation.hidden. */
  private hiddenConversations: ChatConversation[] = [];
  /** Deleted or erased since the page loaded, so a list requested earlier can't bring them back. */
  private deletedSessionIds = new Set<string>();
  public activeConversationId: string | null = null;
  public renderedMessages: RenderedChatMessage[] = [];

  public mapLoading: boolean = false;
  public minimized: boolean = false;

  public editingConversationId: string | null = null;
  public editingConversationTitle = '';
  public activeSidebarTab: SidebarTab = 'chat';
  public choosingChatType = false;

  public templates: ReportTemplate[] = [];
  public projects: Project[] = [];

  // Current selected fact
  fact: Fact | null = null;
  visible: boolean = false;
  /** The fact dialog's "Save to" box: a picked project, or the text typed into it. */
  factProjectChoice: ProjectChoice | string | null = null;
  factProjectSuggestions: ProjectChoice[] = [];
  public facts: Fact[] = [];
  public factGroups: FactGroup[] = [];
  public expandedFactId: number | null = null;

  /** True once the projects have loaded, so an empty list really means none. */
  projectsLoaded = false;
  /** The project Save as Fact defaults to; set when exploring for a report's facts. */
  factProjectId: number | null = null;
  /** The fact whose full query is open in the query dialog. */
  queryFact: Fact | null = null;
  queryVisible = false;
  queryCopied = false;
  public highlightSavedQueryId: string | null = null;
  public highlightChatMessageId: string | null = null;
  public editingSavedQueryId: string | null = null;
  public editingSavedQueryTitle = '';
  public sidebarWidthPx = this.loadSidebarWidth();
  // Rendered into index.html by the server (IndexHtmlController). Absent under `ng serve`.
  public appVersion: string | null = null;
  public appBuildTime: string | null = null;
  private resizingSidebar = false;
  /**
   * The width of a report chat's chat column, set by dragging its resize
   * handle; null keeps the stylesheet's default width.
   */
  public reportChatWidthPx: number | null = this.loadReportChatWidth();
  private resizingReportChat = false;
  @ViewChild('chatMain') chatMain?: ElementRef<HTMLElement>;

  /**
   * Matches the `#/internalLocationInspect/<uri>` links that parseText()
   * (chat.state.ts) generates for <location> tags in a chat response. Those
   * links are rendered through [innerHTML] (see
   * buildRenderedMessage/renderMarkdown), so Angular never compiles them and
   * a (click) binding on them would never fire -- the browser just treats
   * them as plain same-page anchor links. Instead we listen for the hash
   * they leave behind and react to that. The name is deliberately not
   * "explorer" or anything else that might collide with a real route added
   * to app.routes.ts down the line -- this hash is never meant to be routed,
   * only intercepted here and cleared.
   */
  private static readonly LOCATION_HASH_PATTERN = /^#\/internalLocationInspect\/(.+)$/;

  @ViewChild('chatContainer') chatContainer?: ElementRef<HTMLElement>;
  @ViewChild('locationMenu') locationMenu?: Menu;

  /** The Select / Inspect choices for the option link the user last clicked. */
  public locationMenuItems: MenuItem[] = [];

  /**
   * The link text of each option of the ambiguous answer the user is
   * choosing from, by URI, so a choice made in the inspector can be shown
   * in the chat by the same name the chat gave it.
   */
  private disambiguationLabels = new Map<string, string>();
  @ViewChild('messageInput') messageInput?: ElementRef<HTMLTextAreaElement>;

  constructor(
    private chatService: ChatService,
    private explorerService: ExplorerCacheService,
    private errorService: ErrorService,
    private messageService: MessageService,
    private confirmationService: ConfirmationService,
    private reportService: ReportService,
    private factService: FactService,
    private projectService: ProjectService,
    private meta: Meta
  ) {
    const versionTag = this.meta.getTag('name="app-version"');
    this.appVersion = versionTag?.content || null;
    this.appBuildTime = versionTag?.dataset['buildTime'] || null;
    this.activeSidebarTab = this.loadActiveSidebarTab();

    this.loadConversations();
    this.reconcilePendingJobs();
    this.syncConversations().then(() => this.loadSavedMessages(this.activeConversation));

    this.onWorkflowStepChange = combineLatest([this.workflowStep$, this.workflowData$]).subscribe(([step, data]) => {
      if (step === WorkflowStep.FullScreenChat && data != null) {
        const go = data as GeoObject;
        const conversation = this.activeConversation;

        if (conversation) {
          const uri = go.properties.uri;
          const label = this.disambiguationLabels.get(uri) ?? go.properties.label;

          this.selectLocation(uri, label);
        }
      }

      this.minimized = step === WorkflowStep.MinimizeChat;
    });

    // Handle the case where a location link's hash is already on the URL
    // when this component is (re)constructed, e.g. a hard refresh.
    this.handleLocationHashNavigation();

    // Report templates arrive with the app's configuration.
    this.onReportTemplatesChange = this.store.select(getReportTemplates).subscribe((templates) => {
      this.templates = templates;
    });

    this.loadProjectsAndFacts();
  }

  ngOnDestroy(): void {
    this.onWorkflowStepChange.unsubscribe();
    this.onReportTemplatesChange.unsubscribe();
  }

  @HostListener('window:hashchange')
  onLocationHashChange(): void {
    this.handleLocationHashNavigation();
  }

  private handleLocationHashNavigation(): void {
    const match = AichatComponent.LOCATION_HASH_PATTERN.exec(window.location.hash);

    if (!match) {
      return;
    }

    // Clear the hash right away: it's not a real route (app.routes.ts has no
    // "/internalLocationInspect/:uri" path), it's only ever meant to carry
    // this one click, and leaving it in place would stop a second click on
    // the same link from ever firing another hashchange event.
    history.replaceState(null, '', window.location.pathname + window.location.search);

    this.inspectLocationUri(decodeURIComponent(match[1]));
  }

  startSidebarResize(event: MouseEvent): void {
    event.preventDefault();
    event.stopPropagation();

    this.resizingSidebar = true;
  }

  @HostListener('document:mousemove', ['$event'])
  onSidebarResize(event: MouseEvent): void {
    if (!this.resizingSidebar || !this.chatContainer) {
      return;
    }

    const rect = this.chatContainer.nativeElement.getBoundingClientRect();
    const nextWidth = event.clientX - rect.left;
    this.sidebarWidthPx = Math.min(this.maxSidebarWidthPx, Math.max(this.minSidebarWidthPx, nextWidth));
  }

  @HostListener('document:mouseup')
  stopSidebarResize(): void {
    if (!this.resizingSidebar) {
      return;
    }

    this.resizingSidebar = false;
    localStorage.setItem(this.SIDEBAR_WIDTH_STORAGE_KEY, this.sidebarWidthPx.toString());
  }

  startReportChatResize(event: MouseEvent): void {
    event.preventDefault();
    event.stopPropagation();

    this.resizingReportChat = true;
  }

  @HostListener('document:mousemove', ['$event'])
  onReportChatResize(event: MouseEvent): void {
    if (!this.resizingReportChat || !this.chatMain) {
      return;
    }

    const rect = this.chatMain.nativeElement.getBoundingClientRect();
    const max = Math.max(this.minReportChatWidthPx, rect.width - this.minReportSetupWidthPx);

    this.reportChatWidthPx = Math.min(max, Math.max(this.minReportChatWidthPx, rect.right - event.clientX));
  }

  @HostListener('document:mouseup')
  stopReportChatResize(): void {
    if (!this.resizingReportChat) {
      return;
    }

    this.resizingReportChat = false;

    if (this.reportChatWidthPx != null) {
      localStorage.setItem(this.REPORT_CHAT_WIDTH_STORAGE_KEY, this.reportChatWidthPx.toString());
    }
  }

  /** Double-clicking the handle goes back to the default width. */
  resetReportChatWidth(): void {
    this.reportChatWidthPx = null;
    localStorage.removeItem(this.REPORT_CHAT_WIDTH_STORAGE_KEY);
  }

  private loadReportChatWidth(): number | null {
    const raw = localStorage.getItem(this.REPORT_CHAT_WIDTH_STORAGE_KEY);
    const width = raw == null ? NaN : Number(raw);

    return Number.isFinite(width) ? Math.max(this.minReportChatWidthPx, width) : null;
  }

  private loadSidebarWidth(): number {
    const raw = Number(localStorage.getItem(this.SIDEBAR_WIDTH_STORAGE_KEY));

    if (!Number.isFinite(raw)) {
      return 300;
    }

    return Math.min(this.maxSidebarWidthPx, Math.max(this.minSidebarWidthPx, raw));
  }

  get activeConversation(): ChatConversation | undefined {
    return this.conversations.find((c) => c.id === this.activeConversationId);
  }

  get message(): string {
    return this.activeConversation?.draft ?? '';
  }

  set message(value: string) {
    const conversation = this.activeConversation;

    if (conversation) {
      conversation.draft = value;
      this.saveConversations();
    }
  }

  get loading(): boolean {
    return this.activeConversation?.loading ?? false;
  }

  get messageLimitReached(): boolean {
    const conversation = this.activeConversation;

    return conversation ? this.isMessageLimitReached(conversation) : false;
  }

  private isMessageLimitReached(conversation: ChatConversation): boolean {
    const userMessageCount = conversation.messages.filter((m) => m.sender === 'user').length;

    return userMessageCount >= this.MAX_MESSAGES_PER_CONVERSATION;
  }

  /** Starts a new conversation of the same kind as the active one. */
  startFreshConversation(): void {
    this.newConversation(true, this.activeConversation?.type ?? 'exploration');
  }

  saveConversations(): void {
    try {
      localStorage.setItem(this.STORAGE_KEY, JSON.stringify([...this.conversations, ...this.hiddenConversations]));

      if (this.activeConversationId) {
        localStorage.setItem(this.ACTIVE_CONVERSATION_STORAGE_KEY, this.activeConversationId);
      } else {
        localStorage.removeItem(this.ACTIVE_CONVERSATION_STORAGE_KEY);
      }
    } catch (error) {
      console.warn('Failed to save AI chat conversations to localStorage', error);
    }
  }

  private loadConversations(): void {
    const rawConversations = localStorage.getItem(this.STORAGE_KEY);
    const rawActiveConversationId = localStorage.getItem(this.ACTIVE_CONVERSATION_STORAGE_KEY);

    if (!rawConversations) {
      this.newDefaultConversation();
      return;
    }

    try {
      const conversations = JSON.parse(rawConversations) as ChatConversation[];

      if (!Array.isArray(conversations) || conversations.length === 0) {
        this.resetStoredConversationsToDefault();
        return;
      }

      const stored: ChatConversation[] = conversations.map((c) => ({
        id: c.id ?? uuidv4(),
        title: c.title ?? 'New chat',
        sessionId: c.sessionId ?? uuidv4(),
        // Messages saved before `statements` existed don't have it
        messages: Array.isArray(c.messages)
          ? c.messages.map((message) => parseText({ ...message, statements: message.statements ?? [] }))
          : [],
        draft: c.draft ?? '',
        loading: false,
        createdAt: c.createdAt ?? Date.now(),
        type: c.type === 'report' ? 'report' : 'exploration',
        report: c.type === 'report' ? this.normalizeReportSelection(c.report) : undefined,
        saved: c.saved === true,
        hidden: c.hidden === true,
      }));

      this.hiddenConversations = stored.filter((c) => c.hidden);
      this.conversations = stored.filter((c) => !c.hidden);

      const hasRealChatHistory = this.conversations.some(
        (c) =>
          c.saved ||
          c.messages.some((m) => m.purpose === 'standard') ||
          c.draft.trim().length > 0 ||
          c.type === 'report'
      );

      if (!hasRealChatHistory) {
        this.resetStoredConversationsToDefault();
        return;
      }

      const activeStillExists = this.conversations.some((c) => c.id === rawActiveConversationId);

      this.activeConversationId = activeStillExists ? rawActiveConversationId : this.conversations[0].id;

      this.refreshRenderedMessages();
      this.saveConversations();
    } catch (error) {
      console.warn('Failed to load AI chat conversations from localStorage', error);
      this.resetStoredConversationsToDefault();
    }
  }

  private resetStoredConversationsToDefault(): void {
    localStorage.removeItem(this.STORAGE_KEY);
    localStorage.removeItem(this.ACTIVE_CONVERSATION_STORAGE_KEY);

    this.conversations = [];
    this.activeConversationId = null;

    this.newDefaultConversation();
  }

  /**
   * Brings the sidebar in line with the conversations saved on the server:
   * adds the ones this browser doesn't have, takes over their titles, and
   * hides the ones the server no longer lists. Conversations that were never
   * saved (new ones, and chats from before the server saved them) stay.
   */
  private syncConversations(): Promise<void> {
    // One that gets saved while the list is on its way isn't missing from it
    const expected = new Set(this.conversations.filter((c) => c.saved).map((c) => c.sessionId));

    return this.chatService
      .listConversations()
      .then((summaries) => {
        const listed = new Set(summaries.map((s) => s.sessionId));

        for (const summary of summaries) {
          if (!this.deletedSessionIds.has(summary.sessionId)) {
            this.mergeSavedConversation(summary);
          }
        }

        for (const conversation of this.conversations) {
          conversation.hidden =
            expected.has(conversation.sessionId) && !listed.has(conversation.sessionId) && !conversation.loading;
        }

        this.hiddenConversations.push(...this.conversations.filter((c) => c.hidden));
        this.conversations = this.conversations.filter((c) => !c.hidden).sort((a, b) => b.createdAt - a.createdAt);

        if (this.conversations.length === 0) {
          this.newDefaultConversation(false);
        } else if (!this.activeConversation) {
          this.activeConversationId = this.conversations[0].id;
        }

        this.refreshRenderedMessages();
        this.saveConversations();
      })
      .catch((error) => this.errorService.handleError(error));
  }

  private mergeSavedConversation(summary: SavedConversation): void {
    const hidden = this.hiddenConversations.find((c) => c.sessionId === summary.sessionId);

    if (hidden) {
      this.hiddenConversations = this.hiddenConversations.filter((c) => c !== hidden);
      this.conversations.push(hidden);
    }

    const conversation = this.conversations.find((c) => c.sessionId === summary.sessionId);

    if (!conversation) {
      const type: ChatType = summary.type === 'REPORT' ? 'report' : 'exploration';

      this.conversations.push({
        id: uuidv4(),
        title: summary.title,
        sessionId: summary.sessionId,
        messages: [],
        draft: '',
        loading: false,
        createdAt: Date.parse(summary.createdDate),
        type,
        report: type === 'report' ? this.normalizeReportSelection(undefined) : undefined,
        saved: true,
      });
    } else if (conversation.saved) {
      conversation.title = summary.title;
    } else {
      // Just saved for the first time, under a title the server made from the
      // prompt. The user may have renamed it already, or been shown a
      // friendlier text than the prompt.
      conversation.saved = true;

      if (conversation.title !== summary.title) {
        this.saveTitleToServer(conversation, summary.title);
      }
    }
  }

  /**
   * Fetches a saved conversation's messages when it is opened. The copy in
   * this browser is kept unless the server has more answers: it can be the
   * more complete one, for a chat started before the server saved them.
   */
  private loadSavedMessages(conversation: ChatConversation | undefined): void {
    if (!conversation?.saved || conversation.loading) {
      return;
    }

    const sessionId = conversation.sessionId;
    const countAnswers = (messages: ChatMessage[]) =>
      messages.filter((m) => m.sender === 'system' && m.purpose === 'standard' && !m.loading).length;

    // Also keeps the user from asking something before the history to send with it is here
    conversation.loading = true;

    this.chatService
      .loadConversation(sessionId)
      .then((messages) => {
        if (conversation.sessionId !== sessionId || countAnswers(messages) <= countAnswers(conversation.messages)) {
          return;
        }

        // The server only has the text sent to the agent
        const displayTexts = new Map(
          conversation.messages.filter((m) => m.displayText).map((m) => [m.text, m.displayText])
        );

        conversation.messages = messages.map((m) =>
          m.sender === 'user' ? { ...m, displayText: displayTexts.get(m.text) } : parseText(m)
        );
      })
      .catch((error) => this.errorService.handleError(error))
      .finally(() => {
        // Erasing the conversation in the meantime gave it a new session
        if (conversation.sessionId === sessionId) {
          conversation.loading = false;
          this.refreshRenderedMessages();
          this.saveConversations();
        }
      });
  }

  /** Saves a conversation's new title, going back to the previous one if that fails. */
  private saveTitleToServer(conversation: ChatConversation, previousTitle: string): void {
    const title = conversation.title;

    this.chatService.renameConversation(conversation.sessionId, title).catch((error) => {
      if (conversation.title === title) {
        conversation.title = previousTitle;
        this.saveConversations();
      }

      this.errorService.handleError(error);
    });
  }

  /**
   * Called when an answer arrives, which is when the server has saved the
   * turn. A conversation that was deleted or erased while waiting for it was
   * saved again by that turn, so it is deleted again.
   */
  private onAnswered(sessionId: string): void {
    const conversation = this.conversations.find((c) => c.sessionId === sessionId);

    if (!conversation) {
      this.chatService.deleteConversation(sessionId).catch((error) => this.errorService.handleError(error));
    } else if (!conversation.saved) {
      this.syncConversations();
    }
  }

  private refreshRenderedMessages(): void {
    const conversation = this.activeConversation;

    this.renderedMessages = conversation
      ? [...conversation.messages].reverse().map((message) => this.buildRenderedMessage(conversation, message))
      : [];
  }

  // buildRenderedMessage() spreads each message into a brand-new object every time
  // refreshRenderedMessages() runs (which happens on nearly every chat interaction),
  // so without trackBy, *ngFor's default identity-based diffing sees every message as
  // removed-and-re-added and tears down/rebuilds the whole list. On the reversed
  // (column-reverse) message list that we rely on to stay pinned to the newest
  // message with no manual scrolling, that full rebuild is what makes the view
  // intermittently land back at the oldest message (the top) instead of staying on
  // the newest one (the bottom) after sending a message.
  trackByMessageId(_index: number, msg: RenderedChatMessage): string {
    return msg.id;
  }

  private buildRenderedMessage(conversation: ChatConversation, message: ChatMessage): RenderedChatMessage {
    // parsedText (see chat.model.ts) is only set by parseText() (chat.state.ts);
    // messages that skip it -- the user's own text, or a loading/error
    // placeholder -- fall back to the raw text. A user message may carry a
    // friendlier displayText (such as the name of an object they picked)
    // in place of the text the agent was sent.
    const parsedText = message.parsedText ?? message.displayText ?? message.text ?? '';

    return {
      ...message,
      renderedHtml: message.sender === 'system' ? renderMarkdown(parsedText) : parsedText,
    };
  }

  /** Opens or closes the chooser for what kind of chat to create. */
  toggleChatTypeChooser(): void {
    this.choosingChatType = !this.choosingChatType;
  }

  newConversation(save = true, type: ChatType = 'exploration'): void {
    const id = uuidv4();

    const conversation: ChatConversation = {
      id,
      title: type === 'report' ? 'New report' : 'New chat',
      sessionId: uuidv4(),
      messages: [],
      draft: '',
      loading: false,
      createdAt: Date.now(),
      type,
      report: type === 'report' ? this.normalizeReportSelection(undefined) : undefined,
    };

    this.conversations.unshift(conversation);
    this.activeConversationId = id;
    this.activeSidebarTab = 'chat';
    this.choosingChatType = false;
    this.refreshRenderedMessages();
    this.saveActiveSidebarTab();

    if (save) {
      this.saveConversations();
    }
  }

  private newDefaultConversation(save = true): void {
    const id = uuidv4();

    const conversation: ChatConversation = {
      id,
      title: 'New chat',
      sessionId: uuidv4(),
      messages: this.createDefaultMessages(),
      draft: '',
      loading: false,
      createdAt: Date.now(),
      type: 'exploration',
    };

    this.conversations.unshift(conversation);
    this.activeConversationId = id;
    this.refreshRenderedMessages();

    if (save) {
      this.saveConversations();
    }
  }

  selectConversation(id: string): void {
    this.activeConversationId = id;
    this.activeSidebarTab = 'chat';
    this.refreshRenderedMessages();
    this.saveActiveSidebarTab();
    this.saveConversations();
    this.loadSavedMessages(this.activeConversation);
  }

  setActiveSidebarTab(tab: SidebarTab): void {
    this.activeSidebarTab = tab;
    this.saveActiveSidebarTab();
  }

  private loadActiveSidebarTab(): SidebarTab {
    const stored = localStorage.getItem(this.ACTIVE_SIDEBAR_TAB_STORAGE_KEY);

    return stored === 'queries' || stored === 'facts' ? stored : 'chat';
  }

  private saveActiveSidebarTab(): void {
    localStorage.setItem(this.ACTIVE_SIDEBAR_TAB_STORAGE_KEY, this.activeSidebarTab);
  }

  deleteConversation(event: Event, id: string): void {
    event.stopPropagation();

    const conversation = this.conversations.find((c) => c.id === id);

    if (!conversation) {
      return;
    }

    this.confirmationService.confirm({
      target: event.currentTarget as EventTarget,
      header: 'Delete conversation?',
      message: `Delete "${conversation.title}"? This cannot be undone.`,
      icon: 'pi pi-exclamation-triangle',
      acceptLabel: 'Delete',
      rejectLabel: 'Cancel',
      acceptButtonStyleClass: 'p-button-danger',
      rejectButtonStyleClass: 'p-button-secondary p-button-text',
      accept: () => {
        this.confirmDeleteConversation(id);
      },
    });
  }

  private confirmDeleteConversation(id: string): void {
    const conversation = this.conversations.find((c) => c.id === id);

    if (!conversation) {
      return;
    }

    // One without messages was never saved
    if (!conversation.saved && conversation.messages.length === 0) {
      this.removeConversation(id);
      return;
    }

    this.chatService
      .deleteConversation(conversation.sessionId)
      .then(() => {
        this.deletedSessionIds.add(conversation.sessionId);
        this.removeConversation(id);
      })
      .catch((error) => this.errorService.handleError(error));
  }

  private removeConversation(id: string): void {
    this.conversations = this.conversations.filter((c) => c.id !== id);

    if (this.activeConversationId === id) {
      this.activeConversationId = this.conversations[0]?.id ?? null;
    }

    if (this.conversations.length === 0) {
      this.newConversation(false);
    }

    this.refreshRenderedMessages();
    this.saveConversations();
    this.loadSavedMessages(this.activeConversation);
  }

  startEditingConversationTitle(event: Event, conversation: ChatConversation): void {
    event.stopPropagation();

    this.editingConversationId = conversation.id;
    this.editingConversationTitle = conversation.title;
  }

  saveConversationTitle(event?: Event): void {
    event?.stopPropagation();

    if (!this.editingConversationId) {
      return;
    }

    const conversation = this.conversations.find((c) => c.id === this.editingConversationId);

    if (!conversation) {
      this.cancelConversationTitleEdit(event);
      return;
    }

    const trimmed = this.editingConversationTitle.trim();
    const previousTitle = conversation.title;

    conversation.title = trimmed.length > 0 ? trimmed : this.defaultTitle(conversation);

    // One that isn't saved yet has its title sent once it is (see mergeSavedConversation)
    if (conversation.saved && conversation.title !== previousTitle) {
      this.saveTitleToServer(conversation, previousTitle);
    }

    this.editingConversationId = null;
    this.editingConversationTitle = '';

    this.saveConversations();
  }

  cancelConversationTitleEdit(event?: Event): void {
    event?.stopPropagation();

    this.editingConversationId = null;
    this.editingConversationTitle = '';
  }

  private createDefaultMessages(): ChatMessage[] {
    // return initialState.messages;

    return [];
  }

  private defaultTitle(conversation: ChatConversation): string {
    return conversation.type === 'report' ? 'New report' : 'New chat';
  }

  private updateConversationTitle(conversation: ChatConversation, text: string): void {
    if (conversation.title !== this.defaultTitle(conversation)) {
      return;
    }

    const trimmed = text.trim();
    const previousTitle = conversation.title;

    conversation.title = trimmed.length > 28 ? trimmed.substring(0, 28) + '...' : trimmed;

    if (conversation.saved) {
      this.saveTitleToServer(conversation, previousTitle);
    }
  }

  /**
   * Sends the active conversation's draft, or `text` when given (which
   * leaves the draft alone).
   */
  sendMessage(text?: string, displayText?: string): void {
    const conversation = this.activeConversation;
    const fromDraft = text == null;

    text = (text ?? conversation?.draft ?? '').trim();

    if (!conversation || conversation.loading || !text) {
      return;
    }

    if (this.minimized) {
      this.minimizeChat();
    }

    const message: ChatMessage = {
      id: uuidv4(),
      sender: 'user',
      text,
      displayText,
      mappable: false,
      loading: false,
      purpose: 'standard',
      statements: [],
    };

    if (fromDraft) {
      conversation.draft = '';
      this.resetMessageInputHeight();
    }

    // Everything said before this message: sent with it so the agent knows
    // the conversation (see ChatService.sendMessage).
    const history = [...conversation.messages];

    conversation.messages.push(message);
    this.updateConversationTitle(conversation, displayText ?? text);

    const system: ChatMessage = {
      id: uuidv4(),
      sender: 'system',
      text: '',
      mappable: false,
      loading: true,
      purpose: 'standard',
      statements: [],
    };

    conversation.messages.push(system);
    conversation.loading = true;
    this.refreshRenderedMessages();

    this.saveConversations();

    const conversationId = conversation.id;
    const systemMessageId = system.id;
    const sessionId = conversation.sessionId;

    const request =
      conversation.type === 'report'
        ? this.chatService.assistant(sessionId, message, history, conversation.report, (statusUrl) => {
            // Persist the job's status URL onto the placeholder message so that
            // if the page is closed or reloaded before the job settles,
            // reconcilePendingJobs() can resume polling it (or fail it cleanly)
            // on the next boot instead of leaving a permanent busy spinner.
            system.pendingStatusUrl = statusUrl;
            this.saveConversations();
          })
        : this.chatService.sendMessage(sessionId, message, history, (statusUrl) => {
            // Persist the job's status URL onto the placeholder message so that
            // if the page is closed or reloaded before the job settles,
            // reconcilePendingJobs() can resume polling it (or fail it cleanly)
            // on the next boot instead of leaving a permanent busy spinner.
            system.pendingStatusUrl = statusUrl;
            this.saveConversations();
          });

    request
      .then((response) => {
        this.onAnswered(sessionId);

        const targetConversation = this.conversations.find((c) => c.id === conversationId);

        if (!targetConversation) {
          return;
        }

        const index = targetConversation.messages.findIndex((m) => m.id === systemMessageId);

        if (index !== -1) {
          targetConversation.messages[index] = parseText({
            ...system,
            text: response.text,
            mappable: response.mappable,
            ambiguous: response.ambiguous,
            loading: false,
            location: response.location,
            reasoning: response.reasoning,
            statements: response.statements ?? [],
            mapStatement: response.mapStatement ?? null,
            mapDescription: response.mapDescription ?? null,
            reportSelection: response.reportSelection ?? null,
            pendingStatusUrl: undefined,
          });

          this.refreshRenderedMessages();
          this.saveConversations();
        }
      })
      .catch((error) => {
        console.log('Error', error);
        this.errorService.handleError(error);

        const targetConversation = this.conversations.find((c) => c.id === conversationId);

        if (!targetConversation) {
          return;
        }

        const index = targetConversation.messages.findIndex((m) => m.id === systemMessageId);

        if (index !== -1) {
          targetConversation.messages[index] = {
            ...system,
            text: 'An error occurred',
            loading: false,
            purpose: 'info',
            pendingStatusUrl: undefined,
          };

          this.refreshRenderedMessages();
          this.saveConversations();
        }
      })
      .finally(() => {
        const targetConversation = this.conversations.find((c) => c.id === conversationId);

        if (targetConversation) {
          targetConversation.loading = false;
          this.refreshRenderedMessages();
          this.saveConversations();
        }
      });
  }

  /**
   * Runs once on startup, after conversations are loaded from localStorage.
   *
   * A conversation's "AI is thinking" placeholder message (`loading: true`)
   * is persisted as part of the conversation, but the poll driving it lives
   * only in memory -- so if the page was closed or reloaded while a
   * chat/prompt job was in flight, that placeholder is loaded back with no
   * request actually running behind it, and would otherwise sit there
   * forever as a stuck busy spinner (loadConversations() resets the
   * conversation-level `loading` flag, but not an individual message's).
   *
   * For each conversation left with such a message: if it has a
   * `pendingStatusUrl`, resume polling that job -- this picks up right
   * where things left off whether the job already finished while the page
   * was away, is still running, or is no longer recognized by the server
   * (e.g. it restarted), in which case it fails fast. If there's no
   * `pendingStatusUrl` to check (an older message from before this was
   * tracked, or one that never made it past being created), there's no way
   * to ask the server about it, so it's failed closed instead of being
   * left stuck.
   */
  private reconcilePendingJobs(): void {
    let hadUnresolvableStuckMessage = false;

    for (const conversation of this.conversations) {
      const stuckMessage = conversation.messages.find((m) => m.loading);

      if (!stuckMessage) {
        continue;
      }

      if (stuckMessage.pendingStatusUrl) {
        this.resumePendingMessage(conversation, stuckMessage, stuckMessage.pendingStatusUrl);
      } else {
        conversation.loading = false;
        this.failStuckMessage(conversation, stuckMessage);
        hadUnresolvableStuckMessage = true;
      }
    }

    if (hadUnresolvableStuckMessage) {
      this.refreshRenderedMessages();
      this.saveConversations();
    }
  }

  private resumePendingMessage(conversation: ChatConversation, message: ChatMessage, statusUrl: string): void {
    conversation.loading = true;
    this.refreshRenderedMessages();

    const sessionId = conversation.sessionId;

    this.chatService
      .resumePrompt(statusUrl)
      .then((response) => {
        this.onAnswered(sessionId);

        const index = conversation.messages.findIndex((m) => m.id === message.id);

        if (index !== -1) {
          conversation.messages[index] = parseText({ ...response, id: message.id });
        }
      })
      .catch((error) => {
        // The job either explicitly failed, the server no longer
        // recognizes it (most likely it restarted while this message was
        // pending), or it didn't finish within the polling deadline -- in
        // every case, stop waiting on it.
        this.errorService.handleError(error);
        this.failStuckMessage(conversation, message);
      })
      .finally(() => {
        conversation.loading = false;
        this.refreshRenderedMessages();
        this.saveConversations();
      });
  }

  private failStuckMessage(conversation: ChatConversation, message: ChatMessage): void {
    const index = conversation.messages.findIndex((m) => m.id === message.id);

    if (index === -1) {
      return;
    }

    conversation.messages[index] = {
      ...message,
      text: 'This request was interrupted and could not be completed. Please try again.',
      loading: false,
      purpose: 'info',
      pendingStatusUrl: undefined,
    };
  }

  minimizeChat(): void {
    if (!this.minimized) {
      this.store.dispatch(ExplorerActions.setWorkflowStep({ step: WorkflowStep.MinimizeChat }));
      this.minimized = true;
    } else {
      this.store.dispatch(ExplorerActions.setWorkflowStep({ step: WorkflowStep.MapAndResults }));
      this.minimized = false;
    }
  }

  askNewQuestion(): void {
    this.newConversation();
  }

  formatQueryDate(query: CachedExplorerPages): string {
    return new Date(query.updatedAt).toLocaleString();
  }

  formatQueryMeta(query: CachedExplorerPages): string {
    const total = query.pages.reduce((sum, page) => sum + (page.count ?? page.locations?.length ?? 0), 0);

    return `${total} result${total === 1 ? '' : 's'}`;
  }

  /**
   * True when the agent flagged the message as mappable. Mappable messages
   * carry a map statement, which mapIt runs directly; older messages without
   * one fall back to the map-it agent.
   */
  isMappable(message: ChatMessage): boolean {
    return message.mappable;
  }

  /**
   * Fetches the pages to draw on the map for a message. Messages with a map
   * statement run it directly. Older messages without one fall back to having
   * the map-it agent generate SPARQL from the conversation history.
   */
  private fetchMapPages(message: ChatMessage): Promise<CachedPageResult> | null {
    const statement = message.mapStatement;

    if (statement) {
      return this.explorerService.getPage(statement, null, 0, 100);
    }

    return null;
  }

  scrollToChatMessage(messageId: string): void {
    requestAnimationFrame(() => {
      const el = document.getElementById(this.chatMessageElementId(messageId));
      el?.scrollIntoView({ block: 'center', behavior: 'smooth' });

      if (el) {
        this.highlightChatMessageId = messageId;
        window.setTimeout(() => {
          if (this.highlightChatMessageId === messageId) {
            this.highlightChatMessageId = null;
          }
        }, 1400);
      }
    });
  }

  savedQueryElementId(queryId: string): string {
    return `saved-query-${queryId}`;
  }

  chatMessageElementId(messageId: string): string {
    return `chat-message-${messageId}`;
  }

  mapIt(message: ChatMessage): void {
    const request = this.fetchMapPages(message);

    if (!request) {
      return;
    }

    this.mapLoading = true;

    request
      .then(({ pageCacheId, page }) => {
        let total = page.count;

        if (total === 0) {
          this.messageService.add({
            key: 'explorer',
            severity: 'info',
            summary: 'Info',
            detail: 'The query did not return any results!',
            sticky: true,
          });
          return;
        }

        const step = message.ambiguous ? WorkflowStep.DisambiguateObject : WorkflowStep.MapAndResults;

        this.store.dispatch(
          ExplorerActions.showPagesOnMap({
            pages: [page],
            zoomMap: true,
            step,
            data: { pageCacheId },
          })
        );
      })
      .catch((error) => this.errorService.handleError(error))
      .finally(() => {
        this.mapLoading = false;
      });
  }

  setWorkflowStepDisambiguate(message: ChatMessage): void {
    this.mapLoading = true;

    this.explorerService
      .fullTextLookup(message.location!)
      .then(({ pageCacheId, page }) => {
        this.store.dispatch(
          ExplorerActions.setPages({
            pages: [page],
            zoomMap: true,
          })
        );

        this.store.dispatch(
          ExplorerActions.setWorkflowStep({ step: WorkflowStep.DisambiguateObject, data: { pageCacheId } })
        );
      })
      .catch((error) => this.errorService.handleError(error))
      .finally(() => {
        this.mapLoading = false;
      });
  }

  clear(): void {
    const conversation = this.activeConversation;

    this.store.dispatch(
      ExplorerActions.setPages({
        pages: [
          {
            locations: [],
            statement: '',
            type: null,
            limit: 100,
            offset: 0,
            count: 0,
          },
        ],
        zoomMap: false,
      })
    );

    if (conversation) {
      if (conversation.saved || conversation.messages.length > 0) {
        this.deletedSessionIds.add(conversation.sessionId);
        this.chatService
          .deleteConversation(conversation.sessionId)
          .catch((error) => this.errorService.handleError(error));
      }

      conversation.messages = [];
      conversation.sessionId = uuidv4();
      conversation.saved = false;
      conversation.draft = '';
      conversation.title = this.defaultTitle(conversation);
      conversation.loading = false;
    }

    this.refreshRenderedMessages();
    this.saveConversations();
  }

  onMessageKeydown(event: KeyboardEvent): void {
    if (event.key !== 'Enter' || event.shiftKey) {
      return;
    }

    event.preventDefault();

    if (!this.loading) {
      this.sendMessage();
    }
  }

  resizeMessageInput(textarea: HTMLTextAreaElement): void {
    textarea.style.height = 'auto';
    textarea.style.height = `${Math.min(textarea.scrollHeight, 180)}px`;
    textarea.style.overflowY = textarea.scrollHeight > 180 ? 'auto' : 'hidden';
  }

  private resetMessageInputHeight(): void {
    requestAnimationFrame(() => {
      if (this.messageInput?.nativeElement) {
        this.messageInput.nativeElement.style.height = 'auto';
      }
    });
  }

  /**
   * Clicking an option of the latest, still unanswered ambiguous answer asks
   * whether to select it right away or inspect it first. Links anywhere else
   * are left to their href, which inspects (see handleLocationHashNavigation).
   */
  onMessageContentClick(event: MouseEvent, msg: RenderedChatMessage, last: boolean): void {
    if (!msg.ambiguous || !last || this.activeConversation?.loading) {
      return;
    }

    const anchor = (event.target as HTMLElement | null)?.closest('a');
    const match = AichatComponent.LOCATION_HASH_PATTERN.exec(anchor?.getAttribute('href') ?? '');

    if (!anchor || !match || !this.locationMenu) {
      return;
    }

    event.preventDefault();

    const uri = decodeURIComponent(match[1]);
    const label = anchor.textContent?.trim() || uri;
    const options = this.locationLinks(event.currentTarget as HTMLElement);

    this.locationMenuItems = [
      // The menu covers part of the list, so the choice to use it names it.
      { label: `Use ${label}`, command: () => this.selectLocation(uri, label) },
      { label: 'Inspect', command: () => this.inspectLocationUri(uri, options) },
    ];

    // The menu opens beside whatever element the event names as its
    // currentTarget: give it the link rather than the whole message.
    if (this.locationMenu.visible) {
      this.locationMenu.hide();
    }

    this.locationMenu.show({ currentTarget: anchor });
  }

  /** The URI and link text of each location link inside `container`. */
  private locationLinks(container: HTMLElement): Map<string, string> {
    const links = new Map<string, string>();

    container.querySelectorAll('a').forEach((a) => {
      const match = AichatComponent.LOCATION_HASH_PATTERN.exec(a.getAttribute('href') ?? '');

      if (match) {
        const uri = decodeURIComponent(match[1]);
        links.set(uri, a.textContent?.trim() || uri);
      }
    });

    return links;
  }

  /**
   * Answers an ambiguous question with the chosen object. The agent gets its
   * URI, which identifies it exactly; the chat shows its name.
   */
  private selectLocation(uri: string, label: string): void {
    this.disambiguationLabels.clear();
    this.sendMessage(uri, label);
  }

  /**
   * Opens `uri` in the inspector. `options` are the options of the ambiguous
   * answer it was picked from, if any: the inspector then offers to select
   * whichever of them is inspected.
   */
  private inspectLocationUri(uri: string, options?: Map<string, string>): void {
    this.disambiguationLabels = new Map(options ?? []);
    this.mapLoading = true;

    this.explorerService
      .getAttributes(uri, true)
      .then((geoObject) => {
        this.store.dispatch(
          ExplorerActions.setWorkflowStep({
            step: WorkflowStep.InspectObject,
            data: geoObject,
            zoomMap: true,
            disambiguationCandidates: [...this.disambiguationLabels.keys()],
          })
        );
      })
      .catch((error) => this.errorService.handleError(error))
      .finally(() => {
        this.mapLoading = false;
      });
  }

  /*
   * Report generation chats (the setup panel is ReportSetupComponent)
   */

  get isReportChat(): boolean {
    return this.activeConversation?.type === 'report';
  }

  get activeReport(): ReportSelection | undefined {
    return this.activeConversation?.report;
  }

  get messagePlaceholder(): string {
    if (!this.isReportChat) {
      return 'Type a message...';
    }

    return this.isReportSetupIncomplete(this.activeConversation)
      ? 'Describe your report...'
      : 'Ask the report assistant...';
  }

  /**
   * Replaces the report setup with the selection the report assistant
   * proposed in a message, after asking when that would discard the user's
   * own assignments or notes.
   */
  applyReportSelection(event: Event, message: ChatMessage): void {
    const report = this.activeReport;
    const proposal = message.reportSelection;

    if (!report || !proposal) {
      return;
    }

    const apply = () => {
      report.templateId = proposal.templateId;
      report.projectId = proposal.projectId;
      report.factIds = [...proposal.factIds];
      report.sectionFacts = Object.fromEntries(
        Object.entries(proposal.sectionFacts).map(([name, ids]) => [name, [...ids]])
      );
      report.sectionNotes = { ...proposal.sectionNotes };

      this.saveConversations();
    };

    const hasWork =
      report.factIds.length > 0 || Object.values(report.sectionNotes).some((notes) => notes.trim().length > 0);

    if (!hasWork) {
      apply();
      return;
    }

    this.confirmationService.confirm({
      target: event.currentTarget as EventTarget,
      header: 'Replace report setup?',
      message: "This replaces the report's facts, section assignments and notes with the assistant's proposal.",
      icon: 'pi pi-exclamation-triangle',
      acceptLabel: 'Replace',
      rejectLabel: 'Cancel',
      rejectButtonStyleClass: 'p-button-secondary p-button-text',
      accept: apply,
    });
  }

  private normalizeReportSelection(selection: Partial<ReportSelection> | undefined): ReportSelection {
    return {
      templateId: selection?.templateId ?? null,
      projectId: selection?.projectId ?? null,
      factIds: Array.isArray(selection?.factIds) ? [...selection!.factIds] : [],
      sectionFacts: { ...(selection?.sectionFacts ?? {}) },
      sectionNotes: { ...(selection?.sectionNotes ?? {}) },
    };
  }

  /** True when the report has a template and a project that still exists. */
  private hasTemplateAndProject(report: ReportSelection | undefined): boolean {
    const projectId = report?.projectId;

    return !!report?.templateId && projectId != null && this.projects.some((p) => p.id === projectId);
  }

  private isReportSetupIncomplete(conversation: ChatConversation | undefined): boolean {
    if (conversation?.type !== 'report') {
      return false;
    }

    return !this.hasTemplateAndProject(conversation.report) || conversation.messages.length === 0;
  }

  onProjectCreated(project: Project): void {
    this.projects = [project, ...this.projects.filter((p) => p.id !== project.id)];
  }

  /**
   * Starts a data exploration chat to find facts for a report's project.
   * Save as Fact then defaults to that project.
   */
  exploreForFacts(projectId: number | null): void {
    this.factProjectId = projectId;
    this.newConversation(true, 'exploration');
  }

  /** Asks the report agent to write the report from the current setup. */
  generateReport(format: ReportFormat): void {
    const conversation = this.activeConversation;
    const report = this.activeReport;

    if (!conversation || !report || this.loading || !this.hasTemplateAndProject(report)) {
      return;
    }

    // Disables the Generate button while the job runs.
    conversation.loading = true;

    this.reportService
      .generate(report, format)
      .then((file) => this.downloadBlob(file, `report.${format}`))
      .catch((error) => this.errorService.handleError(error))
      .finally(() => (conversation.loading = false));
  }

  /** Saves `blob` to the user's machine as `filename`. */
  private downloadBlob(blob: Blob, filename: string): void {
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');

    link.href = url;
    link.download = filename;
    document.body.appendChild(link);
    link.click();
    link.remove();

    // Revoke on the next tick so the browser has started the download first.
    setTimeout(() => URL.revokeObjectURL(url));
  }

  toggleFactDetails(fact: Fact): void {
    this.expandedFactId = this.expandedFactId === fact.id ? null : (fact.id ?? null);
  }

  /** A fact's answer text, rendered from markdown like the chat message it came from. */
  factHtml(fact: Fact): string {
    return renderMarkdown(fact.text);
  }

  /** Opens a fact's full query in a dialog; the card shows only its first lines. */
  showFactQuery(event: Event, fact: Fact): void {
    event.stopPropagation();

    this.queryFact = fact;
    this.queryCopied = false;
    this.queryVisible = true;
  }

  copyFactQuery(): void {
    if (this.queryFact != null) {
      navigator.clipboard
        .writeText(this.factStatements(this.queryFact))
        .then(() => (this.queryCopied = true))
        .catch((error) => this.errorService.handleError(error));
    }
  }

  factStatements(fact: Fact): string {
    return (fact.statements ?? []).join('\n\n');
  }

  deleteFact(event: Event, fact: Fact): void {
    event.stopPropagation();

    this.confirmationService.confirm({
      target: event.currentTarget as EventTarget,
      header: 'Delete fact?',
      message: `Delete "${fact.name}"? Reports will no longer be able to use it.`,
      icon: 'pi pi-exclamation-triangle',
      acceptLabel: 'Delete',
      rejectLabel: 'Cancel',
      acceptButtonStyleClass: 'p-button-danger',
      rejectButtonStyleClass: 'p-button-secondary p-button-text',
      accept: () => {
        const id = fact.id;

        if (id == null) {
          return;
        }

        this.factService
          .delete(id)
          .then(() => {
            this.facts = this.facts.filter((f) => f.id !== id);
            this.factGroups = this.groupFactsByProject(this.facts);

            for (const conversation of this.conversations) {
              if (conversation.report) {
                removeFactFromSelection(conversation.report, id);
              }
            }

            this.saveConversations();
          })
          .catch((error) => this.errorService.handleError(error));
      },
    });
  }

  private groupFactsByProject(facts: Fact[]): FactGroup[] {
    const groups = new Map<number, FactGroup>();

    for (const fact of facts) {
      const projectId = fact.projectId ?? -1;
      let group = groups.get(projectId);

      if (!group) {
        group = { projectId, projectName: fact.projectName ?? '', facts: [] };
        groups.set(projectId, group);
      }

      group.facts.push(fact);
    }

    return [...groups.values()];
  }

  createFact(event: Event, message: ChatMessage): void {
    event.stopPropagation();

    this.fact = {
      name: '',
      description: '',
      projectId: null,
      projectName: '',
      statements: message.statements,
      mapStatement: message.mapStatement ?? null,
      text: message.text,
    };

    const preferred =
      this.projects.find((p) => p.id != null && p.id === this.factProjectId) ?? this.projects.find((p) => p.id != null);
    this.factProjectChoice = preferred ? { id: preferred.id!, name: preferred.name } : null;
    this.visible = true;
  }

  /** The answer the fact dialog's fact was saved from, as HTML. */
  get factTextHtml(): string {
    return renderMarkdown(this.fact?.text);
  }

  /**
   * Fills the "Save to" suggestions: the projects whose names contain the
   * query, plus an option to create a project with that name if none has it.
   */
  searchFactProjects(query: string): void {
    const name = query.trim();
    const lower = name.toLowerCase();
    const matches: ProjectChoice[] = this.projects
      .filter((p) => p.id != null && p.name.toLowerCase().includes(lower))
      .map((p) => ({ id: p.id!, name: p.name }));
    const exists = this.projects.some((p) => p.name.toLowerCase() === lower);

    this.factProjectSuggestions = name && !exists ? [...matches, { id: null, name }] : matches;
  }

  /**
   * The project the fact dialog will save to. Typed text that names an
   * existing project means that project; other text means a new project.
   */
  get factProject(): ProjectChoice | null {
    const choice = this.factProjectChoice;

    if (choice == null || typeof choice !== 'string') {
      return choice;
    }

    const name = choice.trim();
    const existing = this.projects.find((p) => p.id != null && p.name.toLowerCase() === name.toLowerCase());

    return existing ? { id: existing.id!, name: existing.name } : name ? { id: null, name } : null;
  }

  /** True when saving the fact dialog will also create a project. */
  get factCreatesProject(): boolean {
    return this.fact?.id == null && this.factProject != null && this.factProject.id == null;
  }

  /**
   * Opens the fact dialog to rename a fact or change its description. The
   * dialog edits a copy, and hides the project; the text and statements the
   * fact was saved from are sent back unchanged.
   */
  editFact(event: Event, fact: Fact): void {
    event.stopPropagation();

    this.fact = { ...fact, statements: [...(fact.statements ?? [])] };
    this.visible = true;
  }

  viewFact(event: Event, fact: Fact): void {
    event.stopPropagation();

    const message: ChatMessage = {
      id: fact.id!.toString(),
      sender: 'system',
      text: fact.text,
      mappable: true,
      ambiguous: false,
      parsedText: fact.text,
      purpose: 'standard',
      statements: fact.statements,
      mapStatement: fact.mapStatement,
    };

    this.mapIt(message);
  }

  saveFact(): void {
    if (this.fact != null && this.fact.id == null) {
      const project = this.factProject;

      if (project == null) {
        return;
      }

      this.fact.projectId = project.id;
      this.fact.projectName = project.id == null ? project.name : '';
    }

    if (this.fact != null) {
      this.factService
        .save(this.fact)
        .then(() => {
          this.fact = null;
          this.visible = false;

          this.loadProjectsAndFacts();
        })
        .catch((error) => this.errorService.handleError(error));
    }
  }

  /**
   * Loads the projects and every project's facts. Both the report wizard and
   * the Facts tab use these; the Save as Fact dialog uses the projects.
   */
  loadProjectsAndFacts(): Promise<void> {
    return this.projectService
      .getAll()
      .then((projects) => {
        this.projects = projects;
        this.projectsLoaded = true;

        return Promise.all(
          projects
            .filter((p) => p.id != null)
            .map((p) =>
              this.factService
                .getByProject(p.id!)
                .then((facts) =>
                  facts.map((f) => ({ ...f, projectId: f.projectId ?? p.id, projectName: f.projectName ?? p.name }))
                )
            )
        );
      })
      .then((factsByProject) => {
        this.facts = factsByProject.flat();
        this.factGroups = this.groupFactsByProject(this.facts);
      })
      .catch((error) => this.errorService.handleError(error));
  }
}
