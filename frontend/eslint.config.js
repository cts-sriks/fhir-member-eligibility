import js from '@eslint/js';
import tseslint from 'typescript-eslint';

export default tseslint.config(
  {
    ignores: [
      'dist/**',
      'coverage/**',
      'playwright-report/**',
      'test-results/**',
      'src/api/generated/**',
    ],
  },

  js.configs.recommended,

  {
    /*
     * Type-aware linting is scoped to TypeScript sources only.
     *
     * `projectService` was previously set globally, which made ESLint try to resolve this very file
     * through the TypeScript project — it is plain JS and sits outside it, so every run failed with
     * "eslint.config.js was not found by the project service". Scoping the parser to .ts/.tsx is the
     * fix; the alternative was enabling allowJs across the project to satisfy one config file.
     */
    files: ['**/*.{ts,tsx}'],
    extends: [...tseslint.configs.recommendedTypeChecked],
    languageOptions: {
      parserOptions: {
        projectService: true,
        tsconfigRootDir: import.meta.dirname,
      },
    },
    rules: {
      // A determination outcome must never be stringly-compared; the union type is exhaustive, and a
      // missed branch would silently render one of the six FR-004 outcomes as another.
      '@typescript-eslint/switch-exhaustiveness-check': 'error',
      '@typescript-eslint/no-unnecessary-condition': 'warn',

      /*
       * Rendering an unavailable MonetaryAmount as 0 is an FR-024 violation: a representative reading
       * $0.00 tells the member the service is free. `|| 0` is the idiom that causes it, so it is
       * banned outright rather than left to review.
       */
      'no-restricted-syntax': [
        'error',
        {
          selector: "LogicalExpression[operator='||'][right.value=0]",
          message: 'Do not default a monetary amount to 0 — render "not available" instead (FR-024).',
        },
        {
          selector: "LogicalExpression[operator='??'][right.value=0]",
          message: 'Do not default a monetary amount to 0 — render "not available" instead (FR-024).',
        },
      ],
    },
  },

  {
    // Config files are not part of the app and are not type-checked here.
    files: ['*.js', '*.config.js'],
    ...tseslint.configs.disableTypeChecked,
  },
);
