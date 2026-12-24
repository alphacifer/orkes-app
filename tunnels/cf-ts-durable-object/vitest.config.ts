import { defineProject } from 'vitest/config';

export default defineProject({
  test: {
    name: {
      label: 'tunnel-cf-ts-durable-object',
      color: 'magenta',
    },
    globals: true,
    include: ['src/**/__tests__/**/*.spec.ts'],
  },
});
