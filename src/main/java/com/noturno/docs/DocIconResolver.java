package com.noturno.docs;

import com.noturno.docs.model.DocRepo;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Resolve automaticamente o icone de uma fonte de documentacao (slug persistido em
 * {@link DocRepo#icon}) a partir dos metadados reais: icone explicito, topicos,
 * linguagem, id/titulo/URL da fonte e, por ultimo, a categoria generica.
 *
 * Nao depende de rede nem de bibliotecas externas: os slugs casam com as chaves do
 * catalogo local de SVGs embutido no desktop (/icons/doc-icons.txt).
 */
public final class DocIconResolver {

    private static final Map<String, String> ALIAS = new HashMap<String, String>();
    private static final Map<String, String> CATEGORY_ICON = new HashMap<String, String>();
    private static final Set<String> KNOWN = new LinkedHashSet<String>();
    /** Aliases com 4+ caracteres ordenados do maior para o menor, para casar substrings em slugs compostos. */
    private static final java.util.List<Map.Entry<String, String>> SUBSTRING_MATCHERS =
            new java.util.ArrayList<Map.Entry<String, String>>();

    static {
        put("java", "openjdk", "jdk", "jre", "javase", "javaee", "jakarta", "corba", "swing", "j2ee");
        put("spring", "springframework", "spring security", "spring data", "spring cloud", "spring mvc");
        put("springboot", "spring boot", "spring-boot", "spring boot 3", "springboot 3");
        put("angular", "angularjs", "angular js", "angular 2", "angular 17", "angular 18", "angular 19");
        put("react", "reactjs", "react js", "react native");
        put("vue", "vuejs", "vue.js", "vue js", "nuxt");
        put("nextjs", "next.js", "next js");
        put("svelte", "sveltekit");
        put("javascript", "js", "ecmascript", "es6", "node js", "nodejs");
        put("typescript", "ts");
        put("nodejs", "node.js", "node js", "nodedotjs", "express", "nestjs", "nest js", "fastify");
        put("deno", "denojs");
        put("python", "py", "python3", "pip");
        put("django", "django rest");
        put("flask", "flask restful");
        put("fastapi", "fast api");
        put("php", "wordpress", "composer", "symfony");
        put("laravel", "artisan");
        put("ruby", "rubydoc");
        put("go", "golang", "goroutine");
        put("rust", "rustlang", "cargo");
        put("dotnet", ".net", "aspnet", "asp.net", "csharp", "c#", "c sharp", "blazor", "entity framework");
        put("kotlin", "kotlin multiplatform", "ktor");
        put("swift", "swiftui");
        put("c", "c99", "c11");
        put("cpp", "c++", "cplusplus", "c plus plus", "stl");
        put("scala", "akka", "play framework");
        put("perl", "cpan");
        put("lua", "luajit");
        put("postgresql", "postgres", "psql", "pgsql", "pl pgsql");
        put("mysql", "mysqld", "mariadb", "phpmyadmin");
        put("mariadb", "maria db");
        put("mongodb", "mongo", "mongoose");
        put("sqlite", "sqlite3");
        put("redis", "redis stack");
        put("elasticsearch", "elastic", "elk", "opensearch", "logstash", "kibana");
        put("rabbitmq", "rabbit mq", "amqp");
        put("kafka", "apache kafka", "kafka streams");
        put("neo4j", "cypher");
        put("influxdb", "influx db");
        put("couchbase", "couch db", "couchdb");
        put("docker", "dockerfile", "docker compose", "compose", "container");
        put("kubernetes", "k8s", "kubectl", "kube");
        put("helm", "helm chart");
        put("maven", "apache maven", "pom.xml", "pom");
        put("gradle", "gradle kotlin", "build.gradle");
        put("tomcat", "apache tomcat", "catalina", "servlet", "jsp");
        put("apache", "apache httpd", "httpd", "mod_rewrite");
        put("nginx", "nginx proxy");
        put("git", "gitflow", "git bash");
        put("github", "github actions", "gh cli");
        put("gitlab", "gitlab ci");
        put("jenkins", "jenkinsfile", "jenkins pipeline");
        put("linux", "unix", "shell script", "posix");
        put("ubuntu", "debian", "apt");
        put("terraform", "hcl", "opentofu");
        put("ansible", "ansible playbook");
        put("hibernate", "hibernate orm", "jpa", "jakarta persistence", "entitymanager");
        put("quarkus", "quarkus io");
        put("junit", "junit5", "junit 5", "junit4", "junit 4");
        put("graphql", "gql", "apollo");
        put("swagger", "openapi", "swagger ui");
        put("owasp", "owasp top 10", "security", "seguranca", "segurança", "autenticacao", "autenticação", "oauth", "jwt");
        put("bash", "gnu bash", "sh", "zsh", "fish");
        put("eclipse", "eclipse ide", "jdt", "jdt ls");
        put("intellij", "intellij idea", "jetbrains", "webstorm", "pycharm");
        put("html", "html5", "xhtml", "jsf", "facelets", "primefaces");
        put("css", "css3", "css modules");
        put("sass", "scss");
        put("tailwind", "tailwindcss", "tailwind css");
        put("bootstrap", "bootstrap 5");
        put("jquery", "jquery ui");
        put("npm", "npmjs", "package.json");
        put("yarn", "yarnpkg");
        put("vite", "vitejs");
        put("webpack", "webpack 5");
        put("eslint", "es lint");
        put("prettier", "prettier io");
        put("jest", "jestjs");
        put("vitest", "vitest dev");
        put("cypress", "cypress io");
        put("postman", "postman collection", "insomnia");
        put("firebase", "firestore", "firebase auth");
        put("supabase", "supabase auth");
        put("prisma", "prisma orm");
        put("sqlalchemy", "sql alchemy", "alembic");
        put("json", "json schema", "jsonpath");
        put("markdown", "md", "commonmark");
        put("curl", "httpie", "wget");
        put("openssl", "tls", "ssl", "x509");
        put("keycloak", "key cloak", "sso");
        put("prometheus", "promql");
        put("grafana", "grafana dashboard");
        put("redhat", "rhel", "fedora", "jboss", "wildfly", "glassfish", "payara", "quarkus redhat");
        put("googlecloud", "gcp", "google cloud", "bigquery");
        put("vagrant", "vagrantfile");
        put("virtualbox", "virtual box");
        put("vmware", "vsphere", "esxi");
        put("kong", "kong gateway");
        put("podman", "podman compose");

        CATEGORY_ICON.put("linguagem", "code");
        CATEGORY_ICON.put("framework", "framework");
        CATEGORY_ICON.put("servidor", "server");
        CATEGORY_ICON.put("ferramenta", "tool");
        CATEGORY_ICON.put("arquitetura", "architecture");
        CATEGORY_ICON.put("seguranca", "security");
        CATEGORY_ICON.put("cli", "terminal");
        CATEGORY_ICON.put("referencia", "reference");
        CATEGORY_ICON.put("geral", "docs");

        KNOWN.addAll(CATEGORY_ICON.values());
        ALIAS.put("sql", "postgresql"); // "sql" e sinônimo do banco SQL (mesmo ícone)
        java.util.List<Map.Entry<String, String>> entries =
                new java.util.ArrayList<Map.Entry<String, String>>(ALIAS.entrySet());
        java.util.Collections.sort(entries, new java.util.Comparator<Map.Entry<String, String>>() {
            @Override public int compare(Map.Entry<String, String> a, Map.Entry<String, String> b) {
                int byLen = b.getKey().length() - a.getKey().length();
                return byLen != 0 ? byLen : a.getKey().compareTo(b.getKey());
            }
        });
        for (Map.Entry<String, String> e : entries) {
            if (e.getKey().length() >= 4) SUBSTRING_MATCHERS.add(e);
        }
    }

    private DocIconResolver() { }

    private static void put(String canonical, String... aliases) {
        KNOWN.add(canonical);
        ALIAS.put(canonical, canonical);
        if (aliases != null) {
            for (String a : aliases) {
                String s = slug(a);
                if (!s.isEmpty()) {
                    ALIAS.put(s, canonical);
                    KNOWN.add(canonical);
                }
            }
        }
    }

    /** Normaliza um texto para chave de icone (minusculas, sem separadores). */
    public static String slug(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    /** Valida/canonicaliza um slug explicito; devolve "" se desconhecido. */
    public static String canonical(String raw) {
        String s = slug(raw);
        if (s.isEmpty()) return "";
        String found = ALIAS.get(s);
        return found == null ? "" : found;
    }

    /** Resolve o icone de uma fonte, preservando um icone explicito ja escolhido. */
    public static String detect(String explicit, DocRepo repo) {
        String c = canonical(explicit);
        if (!c.isEmpty()) return c;
        if (repo == null) return "docs";

        if (repo.topics != null) {
            for (String topic : repo.topics) {
                c = fromText(topic);
                if (!c.isEmpty()) return c;
            }
        }
        c = fromText(repo.language);
        if (!c.isEmpty()) return c;

        String text = nz(repo.id) + " " + nz(repo.title) + " " + nz(repo.name) + " " + repoPath(repo.url);
        c = fromText(text);
        if (!c.isEmpty()) return c;

        return categoryIcon(repo.category);
    }

    /** Procura tokens ou pares de tokens conhecidos dentro de um texto livre. */
    private static String fromText(String text) {
        if (text == null || text.trim().isEmpty()) return "";
        String spaced = text.replaceAll("([a-z0-9])([A-Z])", "$1 $2").toLowerCase(Locale.ROOT);
        String[] tokens = spaced.split("[^a-z0-9]+");
        // pares primeiro (ex.: "spring boot", "node js", "apache maven")
        for (int i = 0; i + 1 < tokens.length; i++) {
            String c = ALIAS.get(tokens[i] + tokens[i + 1]);
            if (c != null) return c;
        }
        for (String t : tokens) {
            String c = ALIAS.get(t);
            if (c != null) return c;
        }
        // Slugs compostos (ex.: "springbootdocs", "documentacaojava8", "reactnative"):
        // casar o alias mais longo contido no texto compacto.
        String compact = slug(text);
        for (Map.Entry<String, String> e : SUBSTRING_MATCHERS) {
            if (compact.contains(e.getKey())) return e.getValue();
        }
        return "";
    }

    /** Remove dominio e owner de uma URL GitHub para nao casar "github" como tecnologia. */
    private static String repoPath(String url) {
        String s = nz(url).replaceFirst("(?i)^https?://[^/]+/", "");
        String[] parts = s.split("/");
        return parts.length > 1 ? parts[1] : (parts.length > 0 ? parts[0] : "");
    }

    private static String categoryIcon(String category) {
        String cat = slug(category);
        String icon = CATEGORY_ICON.get(cat);
        return icon == null ? "docs" : icon;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
