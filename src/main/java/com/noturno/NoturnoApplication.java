package com.noturno;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.support.SpringBootServletInitializer;

@SpringBootApplication(scanBasePackages = "com.noturno")
public class NoturnoApplication extends SpringBootServletInitializer {

    @Override
    protected SpringApplicationBuilder configure(SpringApplicationBuilder application) {
        return application.sources(NoturnoApplication.class);
    }

    public static void main(String[] args) {
        if (shouldRunDesktop(args)) {
            launchDesktop(args);
            return;
        }
        SpringApplication.run(NoturnoApplication.class, args);
    }

    private static boolean shouldRunDesktop(String[] args) {
        boolean server = false;
        for (String arg : args) {
            if ("--server".equals(arg) || "--backend".equals(arg)) server = true;
            if ("--desktop".equals(arg)) return true;
        }
        if (server) return false;
        // default: open desktop UI when JavaFX is available
        return isJavaFxAvailable();
    }

    private static boolean isJavaFxAvailable() {
        try {
            Class.forName("javafx.application.Application");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void launchDesktop(String[] args) {
        boolean backendStarted = false;
        try {
            startEmbeddedBackend(args);
            backendStarted = true;
            Class<?> desktopClass = Class.forName("com.noturno.desktop.NoturnoDesktop");
            Class<?> appClass = Class.forName("javafx.application.Application");
            appClass.getMethod("launch", Class.class, String[].class).invoke(null, desktopClass, args);
            // when desktop window closes, also stop embedded backend/JVM
            System.exit(0);
        } catch (Throwable t) {
            System.err.println("Nao foi possivel abrir a interface desktop: " + t);
            t.printStackTrace();
            if (backendStarted) {
                System.err.println("Backend embutido ja foi iniciado. Encerrando para evitar conflito de porta/H2.");
                System.exit(1);
            } else {
                System.err.println("Iniciando apenas o backend (modo --server)...");
                SpringApplication.run(NoturnoApplication.class, args);
            }
        }
    }

    private static void startEmbeddedBackend(String[] args) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    SpringApplication app = new SpringApplication(NoturnoApplication.class);
                    // avoid headless issues on some JDKs
                    app.setHeadless(false);
                    app.run(args);
                } catch (Exception e) {
                    System.err.println("Erro ao iniciar backend embutido: " + e.getMessage());
                    e.printStackTrace();
                }
            }
        }, "ide-llm-backend");
        t.setDaemon(true);
        t.start();

        // wait briefly for backend to come up (best-effort)
        for (int i = 0; i < 60; i++) {
            if (isBackendUp()) return;
            try { Thread.sleep(500); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); return; }
        }
        System.err.println("Aviso: backend pode ainda estar iniciando. A IDE tentara conectar mesmo assim.");
    }

    private static boolean isBackendUp() {
        try {
            java.net.URL url = new java.net.URL("http://localhost:8080/api/chat/status");
            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(500);
            conn.setReadTimeout(500);
            conn.setRequestMethod("GET");
            int code = conn.getResponseCode();
            conn.disconnect();
            return code >= 200 && code < 500;
        } catch (Exception e) {
            return false;
        }
    }
}
