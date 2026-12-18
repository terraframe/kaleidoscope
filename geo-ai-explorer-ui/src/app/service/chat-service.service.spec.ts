/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
import { TestBed } from '@angular/core/testing';
import { provideHttpClient, withXhr } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { ChatService } from './chat-service.service';
import { ChatMessage } from '../models/chat.model';
import { apiBase } from './url.util';

describe('ChatServiceService', () => {
  let service: ChatService;
  let httpTesting: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(withXhr()), provideHttpClientTesting()],
    });
    service = TestBed.inject(ChatService);
    httpTesting = TestBed.inject(HttpTestingController);
  });

  it('should be created', () => {
    expect(service).toBeTruthy();
  });

  it('sends the prompt in a POST body', () => {
    const prompt = 'SELECT ?s ?p ?o WHERE { ?s ?p ?o } ' + 'x'.repeat(20000);

    service.sendMessage(
      'session-1',
      {
        id: 'm1',
        sender: 'user',
        text: prompt,
        mappable: false,
        purpose: 'standard',
        statements: [],
      },
      []
    );

    const request = httpTesting.expectOne(apiBase() + 'api/chat/prompt/start');

    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ sessionId: 'session-1', prompt: prompt, history: [] });
    expect(request.request.urlWithParams).not.toContain('prompt=');
  });

  it('sends the earlier conversation, without placeholders or error notices', () => {
    const history: ChatMessage[] = [
      { id: 'u1', sender: 'user', text: 'What floods?', mappable: false, purpose: 'standard', statements: [] },
      { id: 's1', sender: 'system', text: 'Reach 25 floods.', mappable: true, purpose: 'standard', statements: [] },
      { id: 'u2', sender: 'user', text: 'And then?', mappable: false, purpose: 'standard', statements: [] },
      { id: 's2', sender: 'system', text: 'An error occurred', mappable: false, purpose: 'info', statements: [] },
      { id: 's3', sender: 'system', text: '', mappable: false, loading: true, purpose: 'standard', statements: [] },
      { id: 'i1', sender: 'system', text: 'Welcome!', mappable: false, purpose: 'info', statements: [] }
    ];

    service.sendMessage('session-1', { id: 'm1', sender: 'user', text: 'Map those', mappable: false, purpose: 'standard', statements: [] }, history);

    const request = httpTesting.expectOne(apiBase() + 'api/chat/prompt/start');

    expect(request.request.body.history).toEqual([
      { type: 'USER', content: 'What floods?' },
      { type: 'AI', content: 'Reach 25 floods.' },
      { type: 'USER', content: 'And then?' }
    ]);
  });

  it('loads the messages of a saved conversation', async () => {
    const loaded = service.loadConversation('s 1');

    httpTesting.expectOne(apiBase() + 'api/chat/conversations/s%201').flush([
      { type: 'USER', content: 'How many?', response: null, createdDate: '2026-01-02T03:04:05Z' },
      {
        type: 'AI',
        content: 'There are 3',
        response: { content: 'There are 3', mappable: true, statements: null, mapStatement: 'SELECT' },
        createdDate: '2026-01-02T03:04:06Z',
      },
    ]);

    const messages = await loaded;

    expect(messages.map((m) => [m.sender, m.text])).toEqual([
      ['user', 'How many?'],
      ['system', 'There are 3'],
    ]);
    expect(messages[1].mapStatement).toBe('SELECT');
    expect(messages[1].statements).toEqual([]);
  });

  it('counts a conversation the server does not have as deleted, but not other failures', async () => {
    const missing = service.deleteConversation('s1');
    httpTesting.expectOne(apiBase() + 'api/chat/conversations/s1').flush('', { status: 404, statusText: 'Not Found' });
    await expectAsync(missing).toBeResolved();

    const failed = service.deleteConversation('s2');
    httpTesting.expectOne(apiBase() + 'api/chat/conversations/s2').flush('', { status: 500, statusText: 'Error' });
    await expectAsync(failed).toBeRejected();
  });

  it('saves a report setup with the title to create the conversation under', async () => {
    const selection = { templateId: null, projectId: 1, factIds: [101], sectionFacts: {}, sectionNotes: {} };

    const saved = service.saveReportSelection('a b', 'New report', selection);

    const request = httpTesting.expectOne(apiBase() + 'api/chat/conversations/a%20b/report-selection');
    expect(request.request.method).toBe('PUT');
    expect(request.request.body).toEqual({ title: 'New report', reportSelection: selection });
    request.flush({ sessionId: 'a b', title: 'New report', type: 'REPORT', createdDate: '', reportSelection: selection });

    await expectAsync(saved).toBeResolved();
  });
});
