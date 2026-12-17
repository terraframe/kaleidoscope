/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
import { ApplicationConfig } from '@angular/core';
import { provideAnimations } from '@angular/platform-browser/animations';
import { provideAnimationsAsync } from '@angular/platform-browser/animations/async';
import { provideRouter } from '@angular/router';
import { provideHttpClient, withInterceptors, withXhr } from '@angular/common/http';
import { provideStore } from '@ngrx/store';
import { provideOptimus } from '@openng/optimus-ui/config';
import Aura from '@openng/optimus-ui-themes/aura';

import { routes } from './app.routes';
import { chatReducer } from './state/chat.state';
import { MessageService } from '@openng/optimus-ui/api';
import { explorerReducer } from './state/explorer.state';
import { authInterceptor } from './service/auth-interceptor.service';

export const appConfig: ApplicationConfig = {
    providers: [
        provideHttpClient(withXhr(), withInterceptors([authInterceptor])),
        provideRouter(routes),
        provideAnimations(),
        provideAnimationsAsync(),
        provideOptimus({
            theme: {
                preset: Aura,
                options: {
                    darkModeSelector: '.app-dark'
                }
            }
        }),
        provideStore({
            chat: chatReducer,
            explorer: explorerReducer
        }),
        MessageService,
    ]
};
