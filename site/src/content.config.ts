import { defineCollection, z } from 'astro:content';
import { glob } from 'astro/loaders';
import { docsLoader } from '@astrojs/starlight/loaders';
import { docsSchema } from '@astrojs/starlight/schema';

export const collections = {
  docs: defineCollection({ loader: docsLoader(), schema: docsSchema() }),
  releases: defineCollection({
    loader: glob({ pattern: '**/*.md', base: './src/content/releases' }),
    schema: z.object({
      title: z.string(),
      description: z.string(),
      version: z.string().regex(/^[0-9A-Za-z.+-]+$/),
      date: z.coerce.date(),
      // Marks a release that fixes a security issue; the app then says "Security update" (release-data.mjs).
      security: z.boolean().default(false),
    }),
  }),
};
