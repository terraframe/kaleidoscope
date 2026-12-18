/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
import { GeoObject } from './geoobject.model';
import { ReportSelection } from './report.model';

export interface ChatMessage {
  id: string;
  sender: 'user' | 'system';
  text: string;

  /**
   * What the chat shows in place of `text`, on a user message whose text is
   * meant for the agent rather than the reader: picking one option of an
   * ambiguous answer sends its URI but shows its name.
   */
  displayText?: string;

  mappable: boolean;
  ambiguous?: boolean;
  location?: string;
  parsedText?: string;
  loading?: boolean;
  purpose: 'info' | 'standard';
  statements: string[];

  /**
   * SPARQL, written by the chat agent alongside its answer, returning the
   * lowest-level objects the answer is based on (with geometries) so the
   * user can visually audit it on a map. Only present when the agent set
   * mapIt (mappable); absent on messages saved before this field existed.
   */
  mapStatement?: string | null;

  /**
   * One sentence from the chat agent saying which locations the map
   * statement shows, such as "Structures at risk under No Mitigation but not
   * the Combo Plan". Shown as the tooltip of the View on Map button; absent
   * on older messages.
   */
  mapDescription?: string | null;

  /**
   * Optional chain-of-thought / rationale the model produced alongside its
   * answer. When present, the UI surfaces it via a hover popup instead of
   * showing it inline with the response.
   */
  reasoning?: string;

  /**
   * A first pass of the report's setup that the report assistant proposed,
   * already checked by the server. The message offers to apply it to the
   * report setup panel. Only on report assistant answers.
   */
  reportSelection?: ReportSelection | null;
}

export interface ServerChatResponse {
  content: string;
  sessionId: string;
  mappable: boolean;
  ambiguous: boolean;
  conversationTitle?: string;
  location?: string;
  reasoning?: string;
  statements: string[];
  mapStatement?: string | null;
  mapDescription?: string | null;
  reportSelection?: ReportSelection | null;
}

/** A conversation saved on the server, from GET api/chat/conversations. */
export interface SavedConversation {
  sessionId: string;
  title: string;
  type: 'EXPLORATION' | 'REPORT';
  /** ISO-8601 timestamp. */
  createdDate: string;
  /** The report setup as the user last saved it; null until they do, and for other conversations. */
  reportSelection?: ReportSelection | null;
}

/** One message of a saved conversation, from GET api/chat/conversations/{sessionId}. */
export interface SavedConversationMessage {
  type: 'USER' | 'AI';
  content: string;
  /** The whole answer as it was first returned; null for the user's messages. */
  response: ServerChatResponse | null;
  createdDate: string;
}

export interface TypeSummary {
  type: string;
  count: number;
}

export interface LocationPage {
  statement: string;
  type: string | null;
  locations: GeoObject[];
  limit: number;
  offset: number;
  count: number;
  sortField?: string | null;
  sortDirection?: 'asc' | 'desc' | null;
  availableTypes?: TypeSummary[];
}

/**
 * Returned immediately by the /api/chat/prompt/start and
 * /api/chat/get-locations/start endpoints. The actual response is fetched
 * by polling JobStatusResponse via the returned jobId.
 */
export interface JobStartResponse {
  jobId: string;
}

/**
 * Polled from /api/chat/prompt/status/{jobId} and
 * /api/chat/get-locations/status/{jobId} until status is SUCCEEDED or
 * FAILED. `result` is only populated once SUCCEEDED.
 */
export interface JobStatusResponse<T> {
  jobId: string;
  status: 'PENDING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED';
  result?: T;
  errorMessage?: string;
}

export interface Fact {
  id?: number;
  name: string;
  description: string;
  text: string;
  statements: string[];
  mapStatement?: string | null;
  projectId?: number | null;
  projectName?: string;
}

export interface Project {
  id?: number;
  name: string;
}
