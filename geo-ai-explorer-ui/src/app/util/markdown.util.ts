/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
import { marked } from 'marked';

const cache = new Map<string, string>();

/**
 * Renders markdown to HTML for [innerHTML]. Results are cached by source
 * text, since templates call this on every change detection pass.
 */
export function renderMarkdown(text: string | undefined | null): string {
  const source = text ?? '';
  const cached = cache.get(source);

  if (cached != null) {
    return cached;
  }

  const rendered = marked.parse(source, {
    breaks: true,
    gfm: true,
  }) as string;

  cache.set(source, rendered);

  return rendered;
}
