import {getNodeByPath, setNodeProperty} from '@jahia/cypress';
import {
    AWSTATS_REPORT_URL,
    LANGUAGE,
    callAction,
    clearAllSiteConfigs,
    createSiteConfig,
    createTopPagesNode,
    ensureModuleEnabled,
    ensureSettingsRoot,
    readJsonResult,
    readProperty,
    removeNodeIfPresent,
    SITE_KEY
} from '../support/toppages';

/**
 * The settings an editor gives one Top Pages component: how many months it adds up, how many
 * pages it lists, and the AWStats report it reads when it overrides the configuration.
 *
 * The values go in through the same JCR GraphQL save the content editor uses, so a value the
 * node type refuses comes back as the ordinary save error.
 */
describe('Top Pages component settings', () => {
    const reportName = 'e2e-settings-report';
    const containerPath = `/sites/${SITE_KEY}/contents/toppages-settings-e2e`;

    // Straight out of tests/assets/awstats/awstats.pl, in ranking order.
    const expectedTitles = ['Home', 'Our company', 'Contact us', 'News and events', 'Legal notice'];
    const expectedCounts = [5000, 4200, 3100, 1750, 900];

    /** What cy.apollo yields: it catches a GraphQL error and yields it instead of failing. */
    interface SaveOutcome {
        data?: {jcr?: {addNode?: {uuid?: string}}};
        graphQLErrors?: Array<{message: string}>;
    }

    const expectSaveRefused = (outcome: SaveOutcome): void => {
        expect(outcome?.data?.jcr?.addNode, 'stored node').to.be.undefined;
        expect(outcome?.graphQLErrors, 'save errors').to.be.an('array').that.is.not.empty;
    };

    const expectSaveAccepted = (outcome: SaveOutcome): void => {
        expect(outcome?.graphQLErrors, 'save errors').to.be.undefined;
        expect(outcome?.data?.jcr?.addNode?.uuid, 'stored node').to.be.a('string');
    };

    const expectNotStored = (path: string): void => {
        getNodeByPath(path, [], LANGUAGE).then((result: {data?: {jcr?: {nodeByPath?: unknown}}}) => {
            expect(result?.data?.jcr?.nodeByPath ?? null, `node ${path}`).to.be.null;
        });
    };

    before(() => {
        cy.login();
        ensureModuleEnabled();
        ensureSettingsRoot();
        clearAllSiteConfigs();
        createSiteConfig(reportName, {awStatsUrl: AWSTATS_REPORT_URL});
        removeNodeIfPresent(containerPath);
        cy.apollo({
            mutationFile: 'graphql/jcr/mutation/addNode.graphql',
            variables: {
                parentPathOrId: `/sites/${SITE_KEY}/contents`,
                name: 'toppages-settings-e2e',
                primaryNodeType: 'jnt:contentList'
            }
        });
    });

    after(() => {
        cy.login();
        removeNodeIfPresent(containerPath);
        clearAllSiteConfigs();
    });

    describe('months and number of results', () => {
        it('saves a component that adds up 24 months and lists 100 pages', () => {
            cy.login();
            const path = `${containerPath}/top-pages-largest`;
            createTopPagesNode(containerPath, 'top-pages-largest', {
                jahiaSite: reportName,
                numberOfResults: 100,
                nMonths: 24
            }).then(expectSaveAccepted);

            readProperty(path, 'nMonths').should('eq', '24');
            readProperty(path, 'numberOfResults').should('eq', '100');
        });

        it('adds up one report for each of the 24 months', () => {
            // The fixture serves the same five rows whatever month is asked for, so each month
            // read adds the fixture counts once more.
            cy.login();
            callAction(`${containerPath}/top-pages-largest`, 'updateTopPages').then(response => {
                expect(response.status).to.eq(200);
                const pages = (response.body as {topPages: Array<{title: string; count: number}>}).topPages;
                expect(pages.map(p => p.title)).to.deep.equal(expectedTitles);
                expect(pages.map(p => p.count)).to.deep.equal(expectedCounts.map(c => c * 24));
            });
        });

        it('saves a component that adds up one month and lists one page', () => {
            cy.login();
            const path = `${containerPath}/top-pages-smallest`;
            createTopPagesNode(containerPath, 'top-pages-smallest', {
                jahiaSite: reportName,
                numberOfResults: 1,
                nMonths: 1
            }).then(expectSaveAccepted);

            callAction(path, 'updateTopPages').then(response => {
                const pages = (response.body as {topPages: Array<{title: string}>}).topPages;
                expect(pages.map(p => p.title)).to.deep.equal(['Home']);
            });
        });

        it('refuses to save a component that adds up more than 24 months', () => {
            cy.login();
            createTopPagesNode(containerPath, 'top-pages-25-months', {
                jahiaSite: reportName,
                nMonths: 25
            }).then(expectSaveRefused);
            expectNotStored(`${containerPath}/top-pages-25-months`);
        });

        it('refuses to save a component that lists more than 100 pages', () => {
            cy.login();
            createTopPagesNode(containerPath, 'top-pages-101-results', {
                jahiaSite: reportName,
                numberOfResults: 101
            }).then(expectSaveRefused);
            expectNotStored(`${containerPath}/top-pages-101-results`);
        });

        it('refuses to save a component that lists no page', () => {
            cy.login();
            createTopPagesNode(containerPath, 'top-pages-no-results', {
                jahiaSite: reportName,
                numberOfResults: 0
            }).then(expectSaveRefused);
            expectNotStored(`${containerPath}/top-pages-no-results`);
        });

        it('keeps the saved number of months when an edit asks for 36', () => {
            cy.login();
            const path = `${containerPath}/top-pages-largest`;
            setNodeProperty(path, 'nMonths', '36', LANGUAGE).then((outcome: {graphQLErrors?: unknown[]}) => {
                expect(outcome?.graphQLErrors, 'save errors').to.be.an('array').that.is.not.empty;
            });
            readProperty(path, 'nMonths').should('eq', '24');
        });
    });

    describe('own AWStats report', () => {
        const ownReportPath = `${containerPath}/top-pages-own-report`;
        const otherHostPath = `${containerPath}/top-pages-other-host`;

        it('reads its own AWStats URL when it uses the host of a configured report', () => {
            cy.login();
            createTopPagesNode(containerPath, 'top-pages-own-report', {
                jahiaSite: reportName,
                numberOfResults: 5,
                nMonths: 1,
                overrideConfig: true,
                awStatsUrl: AWSTATS_REPORT_URL,
                includeFilter: '',
                excludeFilter: ''
            }).then(expectSaveAccepted);

            callAction(ownReportPath, 'updateTopPages').then(response => {
                expect(response.status).to.eq(200);
                const pages = (response.body as {topPages: Array<{title: string; count: number}>}).topPages;
                expect(pages.map(p => p.title)).to.deep.equal(expectedTitles);
                expect(pages.map(p => p.count)).to.deep.equal(expectedCounts);
            });
            readProperty(ownReportPath, 'lastErrorReceived').should('eq', '');
        });

        it('shows the report host message and keeps its last result when its own AWStats URL uses another host', () => {
            cy.login();
            createTopPagesNode(containerPath, 'top-pages-other-host', {
                jahiaSite: reportName,
                numberOfResults: 5,
                nMonths: 1,
                overrideConfig: true,
                awStatsUrl: 'https://stats.example.com/awstats.pl',
                includeFilter: '',
                excludeFilter: ''
            }).then(expectSaveAccepted);

            // A result from an earlier update, which an update that reads nothing leaves as it is.
            const earlier = {topPages: [{title: 'Earlier result', href: 'https://www.example.com/', count: 7}]};
            setNodeProperty(otherHostPath, 'jsonResult', JSON.stringify(earlier), LANGUAGE);

            callAction(otherHostPath, 'updateTopPages');

            readProperty(otherHostPath, 'lastErrorReceived').should(value => {
                expect(value, 'lastErrorReceived').to.contain(
                    'Unable to connect to: the AWStats url must use the host of a configured report'
                );
            });
            readJsonResult(otherHostPath).should('deep.equal', earlier);
        });
    });
});
