// Stands in for Jira Cloud, GitHub, Linear, DeepL, Slack, and Microsoft Teams in the browser suite, so a change can have
// a linked issue whose status is still open (ADR-0041). A change gets linked issues only when
// its code host has an access token, so GitHub is here too. Linear is here so a team can be
// connected, disconnected, and reconnected (ADR-0042). DeepL is here so a release's notes are
// translated with the Organization's glossary, and the page says what the glossary did
// (ADR-0036, amended 2026-11-30): the suite's stack points RELEASEFLOW_DEEPL_BASE_URL here with
// a key DeepL never issued, so nothing reaches or spends on DeepL.
//
// Under /jira it answers the three calls ReleaseFlow makes to Jira: the access check when a
// project is connected, the search a poll runs (nothing is done yet), and the read of one
// issue, always "In Progress". Under /github it answers the access check when a token is
// saved and a pull request's files and commits, all empty. Under /linear it answers the
// team lookup that confirms an API key, for any team, in one workspace, and any other query
// with no data. Under /deepl it answers the four calls ReleaseFlow makes to DeepL: the
// languages a glossary serves (English and Vietnamese), creating a glossary and replacing its
// dictionary, both counting the entries sent, and translating. A translation is the text with
// "(đã dịch)" after each sentence, which reads as Vietnamese to ReleaseFlow's guard; a text that
// holds "kept in English", sent with a glossary, comes back as it was sent, as DeepL once
// answered dbvault (finding 42). Slack and Teams are here so a correction is delivered to a
// message destination (ADR-0046, amended 2026-12-13): a Slack incoming webhook under
// /services/ and a Workflows callback under /powerautomate/ take any message, as each service
// does, and keep nothing. Anything else is a 404. The suite's Compose file points the four API
// base URLs, the Slack host allowlist, and the Teams base URL here; nothing else ever does.
import { createServer } from 'node:http';

const JIRA_PROJECT = /^\/jira\/rest\/api\/3\/project\/([A-Z][A-Z0-9_]*)$/;
const JIRA_ISSUE = /^\/jira\/rest\/api\/3\/issue\/([A-Z][A-Z0-9_]*-[0-9]+)$/;
const GITHUB_PULLS = /^\/github\/repos\/[^/]+\/[^/]+\/pulls$/;
const GITHUB_PULL_LISTS = /^\/github\/repos\/[^/]+\/[^/]+\/pulls\/[0-9]+\/(files|commits)$/;
// The workspace every Linear team here belongs to; source-lifecycle.spec.js signs deliveries
// for it.
const LINEAR_WORKSPACE = '22222222-2222-4222-8222-222222222222';

function answer(response, status, body) {
  response.writeHead(status, { 'Content-Type': 'application/json' });
  response.end(body === undefined ? '' : JSON.stringify(body));
}

function jira(pathname, response) {
  const project = JIRA_PROJECT.exec(pathname);
  if (project) {
    return answer(response, 200, { key: project[1], name: project[1] });
  }
  if (pathname === '/jira/rest/api/3/search/jql') {
    return answer(response, 200, { issues: [], isLast: true });
  }
  const issue = JIRA_ISSUE.exec(pathname);
  if (issue) {
    return answer(response, 200, {
      key: issue[1],
      fields: {
        summary: 'Retention preview',
        description: null,
        issuetype: { name: 'Story' },
        status: { name: 'In Progress', statusCategory: { key: 'indeterminate' } },
      },
    });
  }
  return answer(response, 404, { errorMessages: ['Not found.'] });
}

// DeepL's glossaries, by ID, for as long as the stand-in runs.
const DEEPL_GLOSSARY_DICTIONARIES = /^\/deepl\/v3\/glossaries\/([^/]+)\/dictionaries$/;
const deeplGlossaries = new Map();

function readJson(request, then) {
  let body = '';
  request.setEncoding('utf8');
  request.on('data', (chunk) => {
    body += chunk;
  });
  request.on('end', () => {
    try {
      then(JSON.parse(body));
    } catch {
      then(undefined);
    }
  });
}

function entryCount(tsv) {
  return String(tsv ?? '').split('\n').filter((line) => line.trim() !== '').length;
}

// Each sentence starts with a Vietnamese marker, so ReleaseFlow's untranslated guard, which
// reads an answer sentence by sentence, takes every one as translated.
function translated(text) {
  return String(text).split(/(?<=[.!?;:])\s+|\n+/)
    .map((sentence) => (sentence.trim() === '' ? sentence : `(đã dịch) ${sentence}`))
    .join(' ');
}

function deepl(request, pathname, response) {
  if (request.method === 'GET' && pathname === '/deepl/v3/languages') {
    return answer(response, 200, [
      { lang: 'en', name: 'English', usable_as_source: true, usable_as_target: true },
      { lang: 'vi', name: 'Vietnamese', usable_as_source: true, usable_as_target: true },
    ]);
  }
  if (request.method === 'POST' && pathname === '/deepl/v3/glossaries') {
    return readJson(request, (body) => {
      const dictionaries = Array.isArray(body?.dictionaries) ? body.dictionaries : [];
      const id = `stand-in-${deeplGlossaries.size + 1}`;
      deeplGlossaries.set(id, dictionaries);
      answer(response, 201, {
        glossary_id: id,
        name: body?.name ?? '',
        dictionaries: dictionaries.map((dictionary) => ({
          source_lang: dictionary.source_lang,
          target_lang: dictionary.target_lang,
          entry_count: entryCount(dictionary.entries),
        })),
      });
    });
  }
  const dictionaries = DEEPL_GLOSSARY_DICTIONARIES.exec(pathname);
  if (request.method === 'PUT' && dictionaries) {
    if (!deeplGlossaries.has(dictionaries[1])) {
      return answer(response, 404, { message: 'Glossary not found.' });
    }
    return readJson(request, (dictionary) => answer(response, 200, {
      source_lang: dictionary?.source_lang,
      target_lang: dictionary?.target_lang,
      entry_count: entryCount(dictionary?.entries),
    }));
  }
  if (request.method === 'POST' && pathname === '/deepl/v2/translate') {
    return readJson(request, (body) => {
      const texts = Array.isArray(body?.text) ? body.text : [];
      const withGlossary = typeof body?.glossary_id === 'string';
      answer(response, 200, {
        translations: texts.map((text) => ({
          detected_source_language: 'EN',
          text: withGlossary && /kept in English/i.test(text) ? text : translated(text),
        })),
      });
    });
  }
  return answer(response, 404, { message: 'Not found.' });
}

function github(pathname, response) {
  if (GITHUB_PULLS.test(pathname) || GITHUB_PULL_LISTS.test(pathname)) {
    return answer(response, 200, []);
  }
  return answer(response, 404, { message: 'Not Found' });
}

function linear(request, response) {
  let body = '';
  request.setEncoding('utf8');
  request.on('data', (chunk) => {
    body += chunk;
  });
  request.on('end', () => {
    let document;
    try {
      document = JSON.parse(body);
    } catch {
      return answer(response, 400, { errors: [{ message: 'Not JSON.' }] });
    }
    const id = document?.variables?.id;
    if (typeof document?.query === 'string' && document.query.includes('team(') && typeof id === 'string') {
      return answer(response, 200, { data: { team: { id, key: 'OPS', organization: { id: LINEAR_WORKSPACE } } } });
    }
    return answer(response, 200, { data: {} });
  });
}

const server = createServer((request, response) => {
  const { pathname } = new URL(request.url, 'http://stand-in.invalid');
  if (pathname === '/health') {
    return answer(response, 200, { status: 'UP' });
  }
  const authorization = request.headers.authorization ?? '';
  if (request.method === 'GET' && pathname.startsWith('/jira/') && authorization.startsWith('Basic ')) {
    return jira(pathname, response);
  }
  if (request.method === 'GET' && pathname.startsWith('/github/') && authorization.startsWith('Bearer ')) {
    return github(pathname, response);
  }
  if (request.method === 'POST' && pathname === '/linear/graphql' && authorization !== '') {
    return linear(request, response);
  }
  if (pathname.startsWith('/deepl/') && authorization.startsWith('DeepL-Auth-Key ')) {
    return deepl(request, pathname, response);
  }
  // Slack answers "ok"; a Workflows callback answers 202. Each reads the message and drops it.
  if (request.method === 'POST' && pathname.startsWith('/services/')) {
    request.resume();
    return request.on('end', () => {
      response.writeHead(200, { 'Content-Type': 'text/plain' });
      response.end('ok');
    });
  }
  if (request.method === 'POST' && pathname.startsWith('/powerautomate/')) {
    request.resume();
    return request.on('end', () => answer(response, 202));
  }
  return answer(response, request.method === 'GET' ? 401 : 404, { message: 'Not supported here.' });
});

server.listen(8080, '0.0.0.0');
for (const signal of ['SIGINT', 'SIGTERM']) {
  process.on(signal, () => server.close(() => process.exit(0)));
}
