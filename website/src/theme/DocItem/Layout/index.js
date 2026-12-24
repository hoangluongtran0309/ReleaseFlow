// A docs article: breadcrumbs and the Markdown in the middle column, then the feedback
// question and the pager; "On this page" sits beside it. The doc whose id is "index" is the
// docs home instead, and "api" is the REST API overview in the reference's own frame.
// A page with no translation in this locale shows the English guide, as its edit link does
// (docusaurus.config.js): it says so above the title, and its text is marked as English.

import {useDoc} from '@docusaurus/plugin-content-docs/client';
import useDocusaurusContext from '@docusaurus/useDocusaurusContext';
import Translate from '@docusaurus/Translate';
import ContentVisibility from '@theme/ContentVisibility';
import DocItemContent from '@theme/DocItem/Content';
import DocsHome from '@site/src/components/docs/DocsHome';
import ApiOverview from '@site/src/components/api/ApiOverview';
import {DocBreadcrumbs, DocFeedback, DocMetaProvider, DocPager, DocToc} from '@site/src/components/docs/DocParts';
import styles from '@site/src/components/docs/styles.module.css';

export default function DocItemLayout({children}) {
  const {metadata, toc, frontMatter} = useDoc();
  const {
    i18n: {currentLocale, defaultLocale},
  } = useDocusaurusContext();
  if (metadata.id === 'index') {
    return <DocsHome>{children}</DocsHome>;
  }
  if (metadata.id === 'api') {
    return <ApiOverview metadata={metadata}>{children}</ApiOverview>;
  }
  const showToc = !frontMatter.hide_table_of_contents && toc.length > 0;
  // The docs plugin reads a page's translation when the file exists, and its source says which.
  const englishOnly = currentLocale !== defaultLocale && !metadata.source.startsWith(`@site/i18n/${currentLocale}/`);
  const content = (
    <DocMetaProvider editUrl={metadata.editUrl} lastUpdatedAt={metadata.lastUpdatedAt} lang={englishOnly ? currentLocale : undefined}>
      <DocItemContent>{children}</DocItemContent>
    </DocMetaProvider>
  );
  return (
    <>
      <main className={styles.article}>
        <div className={styles.articleInner}>
          <ContentVisibility metadata={metadata} />
          <article>
            <DocBreadcrumbs />
            {englishOnly && (
              <p className={styles.englishOnly}>
                <Translate id="docs.englishOnly">
                  This page is in English only. Technical documents on the architecture and design decisions are kept in English so that they always match the original.
                </Translate>
              </p>
            )}
            {englishOnly ? <div lang={defaultLocale}>{content}</div> : content}
          </article>
          <DocFeedback />
          <DocPager previous={metadata.previous} next={metadata.next} />
        </div>
      </main>
      {showToc && <DocToc toc={toc} editUrl={metadata.editUrl} lang={englishOnly ? defaultLocale : undefined} />}
    </>
  );
}
