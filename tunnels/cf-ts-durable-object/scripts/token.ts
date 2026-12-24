import { newToken, tokenEntry } from '../src/tokens';

const USAGE = `usage:
  pnpm --filter tunnel-cf-ts-durable-object token add <name>
  pnpm --filter tunnel-cf-ts-durable-object token hash <name> <token>`;

const [command, name, secret] = process.argv.slice(2);

if (command === 'add' && name) {
  const token = await newToken({
    name,
  });

  console.log(
    `Token for ${name} (give it to them; it is not shown again):\n  ${token.secret}`,
  );
  console.log(`Add to the tunnel's TOKENS:\n  ${token.entry}`);
} else if (command === 'hash' && name && secret) {
  console.log(
    await tokenEntry({
      name,
      secret,
    }),
  );
} else {
  console.error(USAGE);
  process.exit(1);
}
