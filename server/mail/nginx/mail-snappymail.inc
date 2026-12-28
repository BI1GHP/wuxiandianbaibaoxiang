# ---- SnappyMail 网页邮箱 /mail/ ----
location ^~ /mail/data/ {
    deny all;
    return 403;
}
location ^~ /mail/ {
    root /opt;
    index index.php;
    try_files $uri $uri/ /mail/index.php?$query_string;
    location ~ \.php(/|$) {
        fastcgi_pass unix:/tmp/php-cgi-82.sock;
        fastcgi_index index.php;
        fastcgi_split_path_info ^(.+\.php)(/.*)$;
        fastcgi_param PATH_INFO $fastcgi_path_info;
        fastcgi_param SCRIPT_FILENAME $document_root$fastcgi_script_name;
        include fastcgi_params;
        fastcgi_read_timeout 120s;
    }
}
