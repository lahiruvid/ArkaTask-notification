output "vm_external_ip" {
  description = "Put this in the VM_HOST GitHub secret (and the API DNS record)."
  value       = google_compute_instance.lite.network_interface[0].access_config[0].nat_ip
}
