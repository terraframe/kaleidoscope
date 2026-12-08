/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
import { v4 as uuidv4 } from 'uuid';
import { createReducer, on, createActionGroup, props, createFeatureSelector, createSelector } from '@ngrx/store';
import { ChatMessage } from '../models/chat.model';
import { MockUtil } from '../mock-util';
import { environment } from '../../environments/environment';

/*
Begin by introducing yourself as a geo-enabled RDF virtual assistant. List the features you are capable of helping the user with, including (but not limited to):
- Finding an object by label, code, location or URI
- Navigating a graph of relationships - for example “What is the total population impacted if channel reach CEMVK_RR_03_ONE_25 floods?”

Finally, end by listing the types and edges inside the dataset.
*/
const initialMessage = `Hello! I'm your geo-enabled RDF virtual assistant, specialized in analyzing spatial and demographic data relationships. Here's what I can help you with:

1. Location-based Queries:
- Find objects by their name, code, or location
- Get detailed information about schools, hospitals, levee areas, and channel reaches
- Explore census tract data and population statistics

2. Relationship Analysis:
- Track water flow patterns through channel reaches
- Identify flood risks and impacted areas
- Analyze school zones and their relationships
- Calculate population impacts from flooding scenarios

3. Spatial Analysis:
- Access geometric data for various features
- Analyze flood zones and leveed areas
- Examine relationships between different geographic entities

The dataset contains interconnected information about:
- Infrastructure: Channel Reaches, Levee Areas, Schools, Hospitals
- Demographics: Census Tracts with population data
- Administrative: School Zones, Leveed Areas
- Property: Real Property data
- Risk Analysis: Flood zones and risk relationships

Key relationships include flood risk assessment, water flow patterns, and population impact analysis, all connected through a robust spatial data structure.
`;

// Standard markdown links: [Label](https://example.com)
const MARKDOWN_LINK_PATTERN = /\[([^\]]+)\]\(([^)]+)\)/g;

// Markdown autolinks: <https://example.com>
const AUTOLINK_PATTERN = /<(https?:\/\/[^>]+)>/g;

// Markdown code: fenced blocks (``` or ~~~, running to the end of the text if
// never closed) and inline code spans (a run of backticks closed by a run of
// the same length).
const CODE_PATTERN = /```[\s\S]*?(?:```|$)|~~~[\s\S]*?(?:~~~|$)|(`+)[\s\S]+?\1/g;

function rewriteLocationLinks(text: string): string {
    return text
        .replace(
            MARKDOWN_LINK_PATTERN,
            (_all, label: string, uri: string) => {
                return `[${label}](#/internalLocationInspect/${encodeURIComponent(uri)})`;
            }
        )
        .replace(
            AUTOLINK_PATTERN,
            (_all, uri: string) => {
                return `[${uri}](#/internalLocationInspect/${encodeURIComponent(uri)})`;
            }
        );
}

/**
 * Points the location links in a chat response at the
 * `#/internalLocationInspect/<uri>` hash that AichatComponent intercepts.
 *
 * Code is left alone: markdown isn't rendered inside it, so a rewritten link
 * would show up as raw `[uri](#/internalLocationInspect/...)` text. This
 * matters most for SPARQL, whose `<http://...>` IRIs look exactly like
 * markdown autolinks.
 */
export function parseText(m: ChatMessage): ChatMessage {
    const message = { ...m };
    const text = message.text ?? '';

    let parsed = '';
    let last = 0;

    for (const code of text.matchAll(CODE_PATTERN)) {
        parsed += rewriteLocationLinks(text.slice(last, code.index)) + code[0];
        last = code.index! + code[0].length;
    }

    message.parsedText = parsed + rewriteLocationLinks(text.slice(last));

    return message;
}


export const ChatActions = createActionGroup({
    source: 'chat',
    events: {
        'Add Message': props<ChatMessage>(),
        'Update Message': props<ChatMessage>(),
        'setMessageAndSession': props<{ messages: ChatMessage[], sessionId: string }>(),
    },
});

export interface ChatStateModel {
    sessionId: string;
    messages: ChatMessage[];
}

export const initialState: ChatStateModel = {messages: [], sessionId: uuidv4()};
// export const initialState: ChatStateModel = {
//     messages: [parseText({ id: '1', sender: 'system', text: initialMessage, mappable: false, ambiguous: false, purpose: 'info' })],
//     sessionId: uuidv4()
// }

// if (environment.mockRequests)
// initialState.messages = MockUtil.messages.map(m => parseText(m));
// initialState.messages = [];


export const chatReducer = createReducer(
    initialState,
    on(ChatActions.addMessage, (state, message) => {

        const messages = [...state.messages];
        messages.push(parseText(message));

        return { ...state, messages }
    }),
    on(ChatActions.updateMessage, (state, message) => {

        const messages = [...state.messages];

        const index = messages.findIndex(m => m.id === message.id)

        if (index != -1) {
            messages[index] = (parseText(message));
            return { ...state, messages }
        }

        return { ...state }
    }),
    on(ChatActions.setMessageAndSession, (state, wrapper) => {
        return { ...state, messages: wrapper.messages, sessionId: wrapper.sessionId }
    }),
);

const selector = createFeatureSelector<ChatStateModel>('chat');

export const getMessages = createSelector(selector, (s) => {
    return s.messages;
});

export const getSessionId = createSelector(selector, (s) => {
    return s.sessionId;
});
