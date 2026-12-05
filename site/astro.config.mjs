import { defineConfig } from 'astro/config';
import starlight from '@astrojs/starlight';

export default defineConfig({
  site: 'https://mqtt-discover.dominikbreu.dev',
  trailingSlash: 'always',
  compressHTML: true,
  build: { format: 'directory' },
  integrations: [
    starlight({
      title: 'MQTT Discover',
      description: 'A desktop workspace for inspecting and publishing MQTT messages.',
      locales: { root: { label: 'English', lang: 'en' } },
      customCss: ['./src/styles/global.css', './src/styles/docs.css'],
      disable404Route: true,
      components: {
        Header: './src/components/DocsHeader.astro',
        Footer: './src/components/DocsFooter.astro',
        ThemeProvider: './src/components/DarkTheme.astro',
        ThemeSelect: './src/components/NoThemeSelect.astro',
      },
      sidebar: [
        { label: 'Guides', items: [
          { label: 'Overview', slug: 'guides' },
          { label: 'Getting started', slug: 'guides/getting-started' },
          { label: 'Connections & security', slug: 'guides/connections' },
          { label: 'Topics & messages', slug: 'guides/topics-and-messages' },
          { label: 'Publishing', slug: 'guides/publishing' },
          { label: 'Workspaces', slug: 'guides/workspaces' },
          { label: 'Troubleshooting', slug: 'guides/troubleshooting' },
        ] },
        { label: 'Downloads', link: '/downloads/' },
        { label: 'Release notes', link: '/releases/' },
      ],
    }),
  ],
});
