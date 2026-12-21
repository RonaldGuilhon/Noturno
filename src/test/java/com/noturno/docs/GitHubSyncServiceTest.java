package com.noturno.docs;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Testes de validacao/parse das URLs do GitHub (sem acesso a rede). */
class GitHubSyncServiceTest {

    @Test
    void shouldParseOwnerAndRepo() {
        GitHubSyncService.RepoRef ref = GitHubSyncService.parseUrl("https://github.com/octocat/Hello-World");
        assertEquals("octocat", ref.owner);
        assertEquals("Hello-World", ref.repo);
        assertEquals("octocat/Hello-World", ref.id());
    }

    @Test
    void shouldAcceptUrlWithoutSchemeAndGitSuffix() {
        GitHubSyncService.RepoRef ref = GitHubSyncService.parseUrl("github.com/user/docs-java.git");
        assertEquals("user", ref.owner);
        assertEquals("docs-java", ref.repo);
    }

    @Test
    void shouldIgnoreExtraPathSegments() {
        GitHubSyncService.RepoRef ref = GitHubSyncService.parseUrl("https://github.com/user/docs-java/tree/main/guia");
        assertEquals("user", ref.owner);
        assertEquals("docs-java", ref.repo);
    }

    @Test
    void shouldRejectNonGithubHost() {
        assertThrows(IllegalArgumentException.class,
                () -> GitHubSyncService.parseUrl("https://gitlab.com/user/docs-java"));
    }

    @Test
    void shouldRejectEmptyUrl() {
        assertThrows(IllegalArgumentException.class, () -> GitHubSyncService.parseUrl(""));
        assertThrows(IllegalArgumentException.class, () -> GitHubSyncService.parseUrl(null));
    }

    @Test
    void shouldRejectUrlWithoutRepo() {
        assertThrows(IllegalArgumentException.class,
                () -> GitHubSyncService.parseUrl("https://github.com/onlyowner"));
    }
}
