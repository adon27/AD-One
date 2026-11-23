package com.adone.app.feature.runbooks.domain

/**
 * Starter runbooks. They are added as ordinary runbooks, so every step can be edited afterwards.
 *
 * Commands are examples to copy into a terminal, never run by the app. They only read or check things, or
 * are everyday maintenance commands, and they use the placeholders example.com, server.example.com and
 * "deploy": replace them before use. None contains a password, a key or anything that deletes data.
 */
object RunbookTemplates {
    private fun s(text: String, note: String = "", command: String = "") = TemplateStep(text, note, command)

    val all: List<RunbookTemplate> = listOf(
        RunbookTemplate(
            key = "website-launch",
            title = "New website launch",
            description = "Checks before and right after a new site goes live.",
            tag = "Launch",
            steps = listOf(
                s("Get written sign-off on content and design from the client"),
                s("Take a full backup of files and database before switching", "Keep it somewhere other than the web server."),
                s("Point DNS to the new server and confirm the records", "Lower the TTL a day before if you can, so the switch is quick.", "dig +short example.com A\ndig +short www.example.com"),
                s("Check the HTTPS certificate is valid for every host name", "Look at the dates and the subject.", "echo | openssl s_client -connect example.com:443 -servername example.com 2>/dev/null | openssl x509 -noout -dates -subject"),
                s("Check http goes to https, and www and non-www end on one address", "", "curl -sSIL http://example.com | grep -iE \"^(HTTP|location)\""),
                s("Send every form and confirm the emails arrive", "Check the spam folder too. Confirm SPF and DKIM for the sending domain."),
                s("Check robots.txt allows indexing and the sitemap loads", "A leftover \"Disallow: /\" from staging is a common mistake.", "curl -sS https://example.com/robots.txt"),
                s("Check the not-found page, favicon, page titles and descriptions"),
                s("Test on a phone and a desktop browser; check page speed"),
                s("Look at the security headers", "", "curl -sSI https://example.com"),
                s("Remove test accounts, sample content and staging-only plugins"),
                s("Schedule backups and test that one restores"),
                s("Add uptime and certificate monitoring", "In AD ONE: Websites & Security."),
                s("Note the domain and hosting renewal dates under the client; put logins in the Vault"),
                s("Tell the client the site is live and hand over what they need"),
            ),
        ),
        RunbookTemplate(
            key = "wordpress-migration",
            title = "WordPress migration",
            description = "Move a WordPress site to a new server or domain with little downtime. Commands use WP-CLI on the server.",
            tag = "WordPress",
            steps = listOf(
                s("Note the PHP and database versions on the old server and match them on the new one", "", "php -v\nwp core version\nwp db query \"SELECT VERSION();\""),
                s("Lower the DNS TTL of the site's records a day ahead"),
                s("Put the old site in maintenance mode or freeze content changes", "Orders and comments made after the copy would be lost."),
                s("Export the database on the old server", "", "wp db export site-backup.sql"),
                s("Archive the site files", "wp-content holds themes, plugins and uploads.", "tar -czf site-files.tar.gz wp-content"),
                s("Copy both files to the new server", "Use scp, rsync or SFTP over SSH.", "rsync -avz site-backup.sql site-files.tar.gz deploy@server.example.com:~/"),
                s("Create the database and its user on the new server, then set them in wp-config.php", "Keep the database password in the Vault, not in a note."),
                s("Import the database on the new server", "", "wp db import site-backup.sql"),
                s("If the address changes, preview the search and replace first", "Run it without --dry-run only after the preview looks right.", "wp search-replace 'https://old.example.com' 'https://new.example.com' --dry-run"),
                s("Test the new site before DNS changes", "Point your own computer at the new server with a hosts file entry, then browse the site."),
                s("Flush caches and permalinks", "", "wp cache flush\nwp rewrite flush"),
                s("Switch DNS to the new server and issue the HTTPS certificate"),
                s("Check logins, forms, payments, media and scheduled tasks on the live site", "", "wp cron event list"),
                s("Keep the old server untouched for a week, then cancel it"),
                s("Update the client's server and renewal details"),
            ),
        ),
        RunbookTemplate(
            key = "linux-hardening",
            title = "New Linux server: hardening basics",
            description = "First hour on a new server. Commands are for Debian and Ubuntu; use your distribution's equivalents.",
            tag = "Security",
            steps = listOf(
                s("Install all updates", "", "sudo apt update\nsudo apt upgrade"),
                s("Create your own user with sudo rights", "Replace deploy with the user name you want.", "sudo adduser deploy\nsudo usermod -aG sudo deploy"),
                s("Install your SSH public key for that user", "Run this on your own computer, not on the server.", "ssh-copy-id deploy@server.example.com"),
                s("Open a second session and confirm key login and sudo work", "Keep the first session open until the end, so a mistake cannot lock you out."),
                s("In the SSH server settings, turn off root login and password login", "Set PermitRootLogin no and PasswordAuthentication no in /etc/ssh/sshd_config, then check the file before reloading.", "sudo sshd -t"),
                s("Reload SSH and test a new login from another window", "", "sudo systemctl reload ssh"),
                s("Turn on the firewall: allow SSH first, then web traffic, then enable it", "Allowing SSH before enabling keeps you connected.", "sudo ufw allow OpenSSH\nsudo ufw allow 80/tcp\nsudo ufw allow 443/tcp\nsudo ufw enable\nsudo ufw status verbose"),
                s("Turn on automatic security updates", "", "sudo apt install unattended-upgrades\nsudo dpkg-reconfigure --priority=low unattended-upgrades"),
                s("Check which services listen on the network and stop what is not needed", "", "sudo ss -tulpn"),
                s("Check the clock and time zone", "", "timedatectl status"),
                s("Set up backups and note where they go"),
                s("Add the server under its client, and put logins and keys in the Vault"),
            ),
        ),
        RunbookTemplate(
            key = "ssl-renewal-check",
            title = "SSL renewal check",
            description = "Confirm a certificate is valid, renews by itself and is served correctly.",
            tag = "SSL",
            steps = listOf(
                s("Read the certificate's dates, issuer and names", "Do this for every host name the site answers on.", "echo | openssl s_client -connect example.com:443 -servername example.com 2>/dev/null | openssl x509 -noout -enddate -issuer -subject -ext subjectAltName"),
                s("Check the full chain is served", "\"Verify return code: 0 (ok)\" means the chain is complete.", "echo | openssl s_client -connect example.com:443 -servername example.com 2>/dev/null | grep -i \"verify return code\""),
                s("If the server renews automatically, test the renewal without changing anything", "This example is for certbot; other ACME clients have a similar test.", "sudo certbot renew --dry-run"),
                s("Check the renewal job is scheduled", "", "systemctl list-timers | grep -iE \"certbot|acme\""),
                s("If you renewed by hand: install the new certificate, test the web server settings, then reload", "nginx -t or apachectl configtest reports a mistake before it can take the site down.", "sudo nginx -t"),
                s("Load the site in a browser and confirm there is no warning"),
                s("Check that http still goes to https", "", "curl -sSI http://example.com | grep -iE \"^(HTTP|location)\""),
                s("Note the new expiry date under the client"),
            ),
        ),
        RunbookTemplate(
            key = "monthly-maintenance",
            title = "Monthly site maintenance",
            description = "A regular round for a site you look after.",
            tag = "Maintenance",
            steps = listOf(
                s("Confirm last night's backup exists and restore one file from it as a test"),
                s("Take a fresh backup before updating anything"),
                s("Update the CMS, themes and plugins; on a busy site try it on staging first"),
                s("Install server updates and check whether a restart is needed", "Debian and Ubuntu shown.", "sudo apt update\nsudo apt list --upgradable"),
                s("Check free disk space and memory", "", "df -h\nfree -m"),
                s("Read the recent errors in the web server and application logs", "", "sudo journalctl -p err --since \"7 days ago\" --no-pager | tail -n 50"),
                s("Check uptime and response time for the month", "In AD ONE: Websites & Security."),
                s("Check certificate and domain expiry dates"),
                s("Send the forms and confirm email still arrives"),
                s("Remove unused plugins, themes and user accounts"),
                s("Click through the main pages and look for broken links or images"),
                s("Log the time in the work log and send the client a short summary"),
            ),
        ),
        RunbookTemplate(
            key = "client-onboarding",
            title = "New client onboarding",
            description = "What to collect and set up when you take on a client.",
            tag = "Clients",
            steps = listOf(
                s("Agree the scope, hours, rate and how to reach each other; get it in writing"),
                s("Add the client and their contact person under Clients & servers"),
                s("List every domain: registrar, renewal date and who owns the account"),
                s("List hosting, servers, email and other paid services with renewal dates and costs"),
                s("Ask for your own access to each account instead of a shared login", "Where that is not possible, change the password and store it in the Vault."),
                s("Put every login in the Vault and note the Vault item's title on the asset"),
                s("Turn on two-step sign-in wherever the provider offers it"),
                s("Check that backups exist and that you can restore from them"),
                s("Add the sites to monitoring for uptime and certificate expiry", "In AD ONE: Websites & Security."),
                s("Check DNS, email delivery records (SPF, DKIM, DMARC) and certificate status", "", "dig +short example.com MX\ndig +short example.com TXT"),
                s("Write down who to call in an emergency and what is out of hours"),
                s("Start a work log entry for the onboarding time"),
            ),
        ),
    )

    fun byKey(key: String): RunbookTemplate? = all.firstOrNull { it.key == key }
}
