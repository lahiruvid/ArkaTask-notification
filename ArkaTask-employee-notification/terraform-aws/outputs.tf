output "vm_external_ip" {
  description = "Put this in the VM_HOST GitHub secret (and the API DNS record)."
  value       = aws_instance.lite.public_ip
}

output "instance_id" {
  description = "EC2 instance ID (console: EC2 > Instances)."
  value       = aws_instance.lite.id
}

output "availability_zone" {
  description = "Where the t3.micro runs."
  value       = aws_instance.lite.availability_zone
}

output "ami" {
  description = "The x86_64 image the VM was created from."
  value       = "${data.aws_ami.os.name} (${data.aws_ami.os.architecture})"
}

output "ssh_deploy" {
  description = "Log in as the deploy user (VM_USER)."
  value       = "ssh ${var.deploy_user}@${aws_instance.lite.public_ip}"
}

output "ssh_admin" {
  description = "Log in as the image's default user, with the same key (for debugging)."
  value       = "ssh ${local.image.login}@${aws_instance.lite.public_ip}"
}
