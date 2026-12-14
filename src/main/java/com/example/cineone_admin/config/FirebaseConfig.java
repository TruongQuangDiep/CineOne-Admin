
package com.example.cineone_admin.config;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.cloud.firestore.Firestore;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.cloud.FirestoreClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

@Configuration
@Slf4j
public class FirebaseConfig {

    @Value("${FIREBASE_SERVICE_ACCOUNT_BASE64:}")
    private String firebaseBase64;

    @Value("${FIREBASE_CREDENTIALS_PATH:firebase-service-account.json}")
    private String credentialsPath;

    @Bean
    public Firestore firestore() {
        try {
            if (FirebaseApp.getApps().isEmpty()) {

                try (InputStream is = loadCredentials()) {

                    FirebaseOptions options = FirebaseOptions.builder()
                            .setCredentials(GoogleCredentials.fromStream(is))
                            .build();

                    FirebaseApp.initializeApp(options);

                    log.info("Khởi tạo Firebase App thành công.");
                }
            }

            return FirestoreClient.getFirestore();

        } catch (Exception e) {
            throw new IllegalStateException(
                    "Không thể khởi tạo Firebase Firestore. Kiểm tra cấu hình credentials.",
                    e
            );
        }
    }

    private InputStream loadCredentials() throws Exception {

        // Ưu tiên biến môi trường khi deploy Cloudflare
        if (firebaseBase64 != null && !firebaseBase64.isBlank()) {

            byte[] decoded = Base64.getDecoder()
                    .decode(firebaseBase64.trim());

            return new ByteArrayInputStream(decoded);
        }

        // Đọc file bên ngoài JAR khi chạy local hoặc Docker
        Path path = Path.of(credentialsPath);

        if (!Files.isRegularFile(path)) {
            throw new IllegalStateException(
                    "Không tìm thấy file Firebase credentials."
            );
        }

        return Files.newInputStream(path);
    }
}
