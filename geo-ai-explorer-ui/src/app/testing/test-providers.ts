/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
import { EnvironmentProviders, Provider } from '@angular/core';
import { provideHttpClient, withXhr } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';
import { provideRouter } from '@angular/router';
import { provideStore } from '@ngrx/store';
import { MessageService } from '@openng/optimus-ui/api';
import { provideOptimus } from '@openng/optimus-ui/config';

import { chatReducer } from '../state/chat.state';
import { explorerReducer } from '../state/explorer.state';

/**
 * The app-wide providers from app.config.ts, with HTTP requests captured by
 * HttpTestingController instead of reaching the server.
 */
export function provideTestApp(): (Provider | EnvironmentProviders)[] {
  return [
    provideHttpClient(withXhr()),
    provideHttpClientTesting(),
    provideRouter([]),
    provideNoopAnimations(),
    provideOptimus(),
    provideStore({
      chat: chatReducer,
      explorer: explorerReducer,
    }),
    MessageService,
  ];
}
