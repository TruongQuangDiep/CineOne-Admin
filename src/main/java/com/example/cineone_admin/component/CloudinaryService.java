package com.example.cineone_admin.component;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.io.IOException;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class CloudinaryService {

    private final Cloudinary cloudinary;

    /**
     * Upload ảnh lên Cloudinary và trả về đường link ảnh an toàn (HTTPS)
     */
    public String uploadImage(MultipartFile file, String folder) throws IOException {
        if (file == null || file.isEmpty()) {
            return null;
        }
        Map<?, ?> uploadResult = cloudinary.uploader().upload(
                file.getBytes(),
                ObjectUtils.asMap(
                        "folder", folder,
                        "resource_type", "image"
                )
        );
        return uploadResult.get("secure_url").toString();
    }

    public String uploadImageFromUrl(String imageUrl, String folder, String publicId) throws IOException {
        if (imageUrl == null || imageUrl.isBlank()) {
            return null;
        }
        byte[] imageBytes = downloadImageBytes(imageUrl.trim());
        Object source = (imageBytes != null && imageBytes.length > 0) ? imageBytes : imageUrl.trim();
        Map<?, ?> uploadResult = cloudinary.uploader().upload(
                source,
                ObjectUtils.asMap(
                        "folder", folder,
                        "public_id", publicId,
                        "overwrite", true,
                        "resource_type", "image"
                )
        );
        return uploadResult.get("secure_url").toString();
    }
    private byte[] downloadImageBytes(String imageUrl) {
        try {
            HttpClient client = HttpClient.newBuilder()
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .connectTimeout(Duration.ofSeconds(10))
                    .build();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(imageUrl))
                    .timeout(Duration.ofSeconds(15))
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .GET()
                    .build();
            HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                return response.body();
            }
        } catch (Exception ignored) {
            // Nếu tải trực tiếp bằng Java lỗi thì fallback để Cloudinary tự fetch URL
        }
        return null;
    }
}