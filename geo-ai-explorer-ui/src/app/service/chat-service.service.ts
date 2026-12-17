/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
import { Injectable } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { v4 as uuidv4 } from 'uuid';

import {
  ChatMessage,
  JobStartResponse,
  SavedConversation,
  SavedConversationMessage,
  ServerChatResponse,
} from '../models/chat.model';
import { ReportSelection } from '../models/report.model';
import { MockUtil } from '../mock-util';
import { environment } from '../../environments/environment';
import { apiBase } from './url.util';
import { pollJob } from './job-polling.util';

@Injectable({
  providedIn: 'root',
})
export class ChatService {
  /*
   * chat/prompt and chat/get-locations both invoke a Bedrock AgentCore
   * harness on the server that can take up to several minutes to respond
   * -- well beyond the ALB's 60 second idle timeout, which was causing
   * 504 Gateway Timeout errors. Instead of waiting on a single long HTTP
   * request, the server now kicks the work off in the background and
   * returns a job id immediately; we poll its status here (see
   * job-polling.util.ts) until it completes. This is all internal to this
   * service -- callers still get back a Promise that resolves/rejects
   * exactly as before, so the busy spinner and every other bit of UI/UX
   * driven off that Promise needs no changes.
   */

  constructor(private http: HttpClient) {}

  /**
   * @param onJobStarted Invoked synchronously (before the job completes)
   * with the job's status URL, as soon as it's known. AichatComponent uses
   * this to stamp the status URL onto its "AI is thinking" placeholder
   * message and persist it, so that if the page is closed or reloaded
   * before the job settles, it can resume polling (or fail the message
   * cleanly) on the next boot via {@link resumePrompt}.
   *
   * @param history The conversation's messages before `message`, oldest
   * first. Sent with every turn: AgentCore Memory is disabled, so the chat
   * agent doesn't remember earlier turns on its own (see the server's
   * HarnessHistory). Placeholders and error notices are left out here, and
   * the server trims it to fit.
   */
  sendMessage(
    sessionId: string,
    message: ChatMessage,
    history: ChatMessage[],
    onJobStarted?: (statusUrl: string) => void
  ): Promise<ChatMessage> {
    if (environment.mockRequests) {
      return new Promise<ChatMessage>((resolve) => {
        setTimeout(() => {
          resolve(MockUtil.message);
        }, 500); // Simulating network delay
      });
    } else {
      // Sent in the body so long prompts aren't limited by URL length
      const params = { sessionId: sessionId, prompt: message.text, history: this.toHistory(history) };

      return firstValueFrom(this.http.post<JobStartResponse>(apiBase() + 'api/chat/prompt/start', params))
        .then(({ jobId }) => {
          const statusUrl = apiBase() + 'api/chat/prompt/status/' + jobId;
          onJobStarted?.(statusUrl);
          return pollJob<ServerChatResponse>(this.http, statusUrl);
        })
        .then((response) => this.toChatMessage(response));
    }
  }

  /**
   * @param onJobStarted Invoked synchronously (before the job completes)
   * with the job's status URL, as soon as it's known. AichatComponent uses
   * this to stamp the status URL onto its "AI is thinking" placeholder
   * message and persist it, so that if the page is closed or reloaded
   * before the job settles, it can resume polling (or fail the message
   * cleanly) on the next boot via {@link resumePrompt}.
   *
   * @param history The conversation's messages before `message`, oldest
   * first. Sent with every turn, as for {@link sendMessage}: each turn runs
   * in a fresh harness session.
   * @param selection The report template and project the user has selected
   * in the report setup panel, if any, so the assistant need not ask for them.
   */
  assistant(
    sessionId: string,
    message: ChatMessage,
    history: ChatMessage[],
    selection?: Pick<ReportSelection, 'templateId' | 'projectId'>,
    onJobStarted?: (statusUrl: string) => void
  ): Promise<ChatMessage> {
    if (environment.mockRequests) {
      return new Promise<ChatMessage>((resolve) => {
        setTimeout(() => {
          resolve(MockUtil.message);
        }, 500); // Simulating network delay
      });
    } else {
      // Sent in the body so long prompts aren't limited by URL length
      const params = {
        sessionId: sessionId,
        prompt: message.text,
        history: this.toHistory(history),
        templateId: selection?.templateId ?? null,
        projectId: selection?.projectId ?? null,
      };

      return firstValueFrom(this.http.post<JobStartResponse>(apiBase() + 'api/chat/assistant/start', params))
        .then(({ jobId }) => {
          const statusUrl = apiBase() + 'api/chat/assistant/status/' + jobId;
          onJobStarted?.(statusUrl);
          return pollJob<ServerChatResponse>(this.http, statusUrl);
        })
        .then((response) => this.toChatMessage(response));
    }
  }

  /**
   * Resumes polling a chat/prompt job from a status URL that was previously
   * handed to `onJobStarted` in {@link sendMessage}. Used on app boot to
   * recover a message that was left mid-flight because the page was closed
   * or reloaded before the original request settled -- see
   * AichatComponent.reconcilePendingJobs. Resolves/rejects exactly like
   * sendMessage's returned Promise (including a fast rejection if the
   * server no longer recognizes the job).
   */
  resumePrompt(statusUrl: string): Promise<ChatMessage> {
    return pollJob<ServerChatResponse>(this.http, statusUrl).then((response) => this.toChatMessage(response));
  }

  /** The logged-in user's saved conversations, newest first, without their messages. */
  listConversations(): Promise<SavedConversation[]> {
    if (environment.mockRequests) {
      return Promise.resolve([]);
    }

    return firstValueFrom(this.http.get<SavedConversation[]>(apiBase() + 'api/chat/conversations'));
  }

  /** The messages of a saved conversation, oldest first. */
  loadConversation(sessionId: string): Promise<ChatMessage[]> {
    return firstValueFrom(this.http.get<SavedConversationMessage[]>(this.conversationUrl(sessionId))).then((messages) =>
      messages.map((m) =>
        m.response
          ? this.toChatMessage(m.response)
          : {
              id: uuidv4(),
              sender: m.type === 'USER' ? 'user' : 'system',
              text: m.content,
              mappable: false,
              purpose: 'standard',
              statements: [],
            }
      )
    );
  }

  renameConversation(sessionId: string, title: string): Promise<SavedConversation> {
    return firstValueFrom(this.http.put<SavedConversation>(this.conversationUrl(sessionId), { title }));
  }

  /** Deletes a saved conversation. One the server doesn't have counts as deleted. */
  deleteConversation(sessionId: string): Promise<void> {
    if (environment.mockRequests) {
      return Promise.resolve();
    }

    return firstValueFrom(this.http.delete<void>(this.conversationUrl(sessionId))).catch((error) => {
      if (!(error instanceof HttpErrorResponse && error.status === 404)) {
        throw error;
      }
    });
  }

  private conversationUrl(sessionId: string): string {
    return apiBase() + 'api/chat/conversations/' + encodeURIComponent(sessionId);
  }

  /**
   * Keeps only real conversation turns: not the "thinking" placeholder
   * (`loading`), nor the error and interruption notices, which are
   * `purpose: 'info'` and were never part of what the agent said.
   */
  private toHistory(messages: ChatMessage[]): { type: 'USER' | 'AI', content: string }[] {
    return messages
      .filter(m => m.purpose === 'standard' && !m.loading && m.text?.trim())
      .map(m => ({
        type: m.sender === 'user' ? 'USER' : 'AI',
        content: m.text
      }));
  }

  private toChatMessage(response: ServerChatResponse): ChatMessage {
    return {
      id: uuidv4(),
      sender: 'system',
      text: response.content,
      mappable: response.mappable,
      ambiguous: response.ambiguous,
      purpose: 'standard',
      location: response.location,
      reasoning: response.reasoning,
      statements: response.statements ?? [],
      mapStatement: response.mapStatement ?? null,
      mapDescription: response.mapDescription ?? null,
      reportSelection: response.reportSelection ?? null,
    };
  }
}
