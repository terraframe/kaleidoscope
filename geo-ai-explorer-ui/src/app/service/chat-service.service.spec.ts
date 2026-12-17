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
});
